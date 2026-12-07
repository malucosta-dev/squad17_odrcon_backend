package com.auditoria.backend.termoacordo;

import com.auditoria.backend.anexo.Anexo;
import com.auditoria.backend.anexo.AnexoService;
import com.auditoria.backend.auth.Usuario;
import com.auditoria.backend.auth.UsuarioRepository;
import com.auditoria.backend.manifestacao.Manifestacao;
import com.auditoria.backend.manifestacao.ManifestacaoRepository;
import com.auditoria.backend.solucao.Proposta_solucao;
import com.auditoria.backend.solucao.Proposta_solucaoRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.jpa.JpaSystemException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

@Service
public class TermoAcordoService {

    private static final String STATUS_MANIFESTACAO_RESOLVIDA = "RESOLVIDA";
    private static final String STATUS_MANIFESTACAO_AGUARDANDO_ASSINATURA = "AGUARDANDO_ASSINATURA";

    private static final Set<String> STATUS_PROPOSTA_EFETIVA = Set.of(
            "ACEITA",
            "CONCLUIDA"
    );

    private static final Set<String> PERFIS_AUTORIZADOS_SESSAO = Set.of(
            "ROLE_ADMIN",
            "ROLE_RESPONSAVEL",
            "ROLE_COLABORADOR"
    );

    private static final Set<String> PERFIS_AUTORIZADOS_BANCO = Set.of(
            "ADMIN",
            "RESPONSAVEL",
            "COLABORADOR"
    );

    private static final Set<String> PERFIS_LEITURA_TERMO_SESSAO = Set.of(
            "ROLE_CLIENTE",
            "ROLE_ADMIN",
            "ROLE_RESPONSAVEL",
            "ROLE_COLABORADOR"
    );

    private static final Set<String> PERFIS_LEITURA_TERMO_BANCO = Set.of(
            "CLIENTE",
            "ADMIN",
            "RESPONSAVEL",
            "COLABORADOR"
    );

    private static final int TAMANHO_MAXIMO_CONTEUDO = 20_000;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final TermoAcordoRepository termoAcordoRepository;
    private final ManifestacaoRepository manifestacaoRepository;
    private final Proposta_solucaoRepository propostaRepository;
    private final UsuarioRepository usuarioRepository;
    private final AnexoService anexoService;
    private final ValidadorAssinaturaPdfService validadorAssinaturaPdfService;
    private final JdbcTemplate jdbcTemplate;

    public TermoAcordoService(
            TermoAcordoRepository termoAcordoRepository,
            ManifestacaoRepository manifestacaoRepository,
            Proposta_solucaoRepository propostaRepository,
            UsuarioRepository usuarioRepository
    ) {
        this(
                termoAcordoRepository,
                manifestacaoRepository,
                propostaRepository,
                usuarioRepository,
                null,
                new ValidadorAssinaturaPdfService(10_485_760L),
                null
        );
    }

    @Autowired
    public TermoAcordoService(
            TermoAcordoRepository termoAcordoRepository,
            ManifestacaoRepository manifestacaoRepository,
            Proposta_solucaoRepository propostaRepository,
            UsuarioRepository usuarioRepository,
            ObjectProvider<AnexoService> anexoServiceProvider,
            ObjectProvider<ValidadorAssinaturaPdfService> validadorProvider,
            ObjectProvider<JdbcTemplate> jdbcTemplateProvider
    ) {
        this(
                termoAcordoRepository,
                manifestacaoRepository,
                propostaRepository,
                usuarioRepository,
                anexoServiceProvider.getIfAvailable(),
                validadorProvider.getIfAvailable(() -> new ValidadorAssinaturaPdfService(10_485_760L)),
                jdbcTemplateProvider.getIfAvailable()
        );
    }

    TermoAcordoService(
            TermoAcordoRepository termoAcordoRepository,
            ManifestacaoRepository manifestacaoRepository,
            Proposta_solucaoRepository propostaRepository,
            UsuarioRepository usuarioRepository,
            AnexoService anexoService,
            ValidadorAssinaturaPdfService validadorAssinaturaPdfService,
            JdbcTemplate jdbcTemplate
    ) {
        this.termoAcordoRepository = termoAcordoRepository;
        this.manifestacaoRepository = manifestacaoRepository;
        this.propostaRepository = propostaRepository;
        this.usuarioRepository = usuarioRepository;
        this.anexoService = anexoService;
        this.validadorAssinaturaPdfService = validadorAssinaturaPdfService;
        this.jdbcTemplate = jdbcTemplate;
    }

    public record PdfTermo(String nomeArquivo, byte[] bytes) {}

    @Transactional
    public TermoAcordoResponse criarRascunho(
            CriarTermoAcordoRequest request,
            Authentication authentication
    ) {
        Usuario usuario = validarUsuarioEquipeAutenticado(authentication);
        String conteudoLimpo = validarConteudo(request.conteudo());

        Manifestacao manifestacao = buscarManifestacaoDaEmpresa(
                request.idManifestacao(),
                usuario.getIdEmpresa()
        );

        Proposta_solucao proposta = travarEValidarPropostaElegivel(
                request.idProposta(),
                manifestacao
        );

        TermoAcordo salvo = criarProximaVersaoJaTravada(
                proposta.getIdProposta(),
                manifestacao.getIdManifestacao(),
                conteudoLimpo
        );

        return TermoAcordoResponse.de(salvo, manifestacao);
    }

    @Transactional
    public TermoAcordoResponse gerarRascunhoAutomatico(
            Integer idManifestacao,
            Integer idPropostaOpcional,
            Authentication authentication
    ) {
        Usuario usuario = validarUsuarioEquipeAutenticado(authentication);
        Manifestacao manifestacao = buscarManifestacaoDaEmpresa(
                idManifestacao,
                usuario.getIdEmpresa()
        );

        if (!manifestacaoResolvida(manifestacao)) {
            throw new TermoAcordoException(
                    HttpStatus.CONFLICT,
                    "O termo de acordo só pode ser gerado para uma manifestação resolvida."
            );
        }

        if (Boolean.TRUE.equals(manifestacao.getAnonimo())) {
            throw new TermoAcordoException(
                    HttpStatus.CONFLICT,
                    "Reclamações anônimas não podem gerar termo de acordo."
            );
        }

        Integer idPropostaAlvo = idPropostaOpcional != null
                ? idPropostaOpcional
                : selecionarPropostaEfetivaDaManifestacao(manifestacao).getIdProposta();

        Proposta_solucao propostaEfetiva = travarEValidarPropostaElegivel(
                idPropostaAlvo,
                manifestacao
        );

        String conteudoGerado = validarConteudo(gerarConteudoFormal(manifestacao, propostaEfetiva));

        TermoAcordo salvo = criarProximaVersaoJaTravada(
                propostaEfetiva.getIdProposta(),
                manifestacao.getIdManifestacao(),
                conteudoGerado
        );

        return TermoAcordoResponse.de(salvo, manifestacao);
    }

    /**
     * Garante de forma idempotente a emissão de um Termo de Acordo formal
     * quando uma manifestação identificada entra em AGUARDANDO_ASSINATURA.
     */
    @Transactional
    public TermoAcordoResponse garantirTermoEmitidoParaManifestacao(
            Manifestacao manifestacao,
            Proposta_solucao propostaAceita
    ) {
        if (manifestacao == null || propostaAceita == null) {
            throw new TermoAcordoException(
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "Dados insuficientes para gerar automaticamente o termo de acordo."
            );
        }

        if (Boolean.TRUE.equals(manifestacao.getAnonimo())) {
            throw new TermoAcordoException(
                    HttpStatus.CONFLICT,
                    "Reclamações anônimas não podem gerar termo de acordo."
            );
        }

        termoAcordoRepository.travarPropostaParaVersionamento(
                propostaAceita.getIdProposta(),
                manifestacao.getIdManifestacao()
        );

        Optional<TermoAcordo> existenteEmitido = termoAcordoRepository
                .findFirstByIdPropostaAndStatusTermoOrderByVersaoDesc(
                        propostaAceita.getIdProposta(),
                        StatusTermoAcordo.EMITIDO
                );
        if (existenteEmitido.isPresent()) {
            return TermoAcordoResponse.de(existenteEmitido.get(), manifestacao);
        }

        String conteudoGerado = validarConteudo(gerarConteudoFormal(manifestacao, propostaAceita));

        // Respeita a trigger PostgreSQL: cria como RASCUNHO e emite em seguida na mesma transação.
        TermoAcordo rascunho = criarProximaVersaoJaTravada(
                propostaAceita.getIdProposta(),
                manifestacao.getIdManifestacao(),
                conteudoGerado
        );
        rascunho.emitir();
        TermoAcordo emitido = salvarComTratamentoDeIntegridade(rascunho);
        return TermoAcordoResponse.de(emitido, manifestacao);
    }

    @Transactional(readOnly = true)
    public TermoAcordoResponse consultarPorId(
            Integer idTermo,
            Authentication authentication
    ) {
        Usuario usuario = validarUsuarioEquipeAutenticado(authentication);
        TermoComManifestacao registro = buscarTermoDaEmpresa(idTermo, usuario.getIdEmpresa());
        return TermoAcordoResponse.de(registro.termo(), registro.manifestacao());
    }

    @Transactional(readOnly = true)
    public List<TermoAcordoResponse> listarPorManifestacao(
            Integer idManifestacao,
            Integer idProposta,
            Authentication authentication
    ) {
        UsuarioAutenticado usuario = validarUsuarioParticipanteAutenticado(authentication);
        Manifestacao manifestacao = buscarManifestacaoDaEmpresa(
                idManifestacao,
                usuario.usuario().getIdEmpresa()
        );
        validarAcessoParticipante(usuario, manifestacao);

        List<TermoAcordo> termos;
        if (idProposta != null) {
            validarPropostaVinculada(idProposta, manifestacao);
            termos = termoAcordoRepository
                    .findByIdManifestacaoAndIdPropostaOrderByVersaoDesc(
                            manifestacao.getIdManifestacao(),
                            idProposta
                    );
        } else {
            termos = termoAcordoRepository
                    .findByIdManifestacaoOrderByIdPropostaAscVersaoDesc(
                            manifestacao.getIdManifestacao()
                    );
        }

        return termos.stream()
                .map(termo -> TermoAcordoResponse.de(termo, manifestacao))
                .toList();
    }

    @Transactional(readOnly = true)
    public PdfTermo gerarPdf(Integer idTermo, Authentication authentication) {
        UsuarioAutenticado usuario = validarUsuarioParticipanteAutenticado(authentication);
        TermoComManifestacao registro = buscarTermoDaEmpresa(idTermo, usuario.usuario().getIdEmpresa());
        Manifestacao manifestacao = registro.manifestacao();
        validarAcessoParticipante(usuario, manifestacao);

        if (Boolean.TRUE.equals(manifestacao.getAnonimo())) {
            throw new TermoAcordoException(
                    HttpStatus.CONFLICT,
                    "Reclamações anônimas não possuem termo de acordo."
            );
        }

        TermoAcordo termo = registro.termo();
        if (termo.getStatusTermo() == StatusTermoAcordo.CANCELADO) {
            throw new TermoAcordoException(
                    HttpStatus.CONFLICT,
                    "Não é possível baixar o PDF de um termo cancelado."
            );
        }

        byte[] pdfBytes = GeradorPdfTermoAcordo.gerarPdf(termo, manifestacao);
        String protocolo = manifestacao.getProtocoloUnico() != null
                ? manifestacao.getProtocoloUnico()
                : String.valueOf(manifestacao.getIdManifestacao());
        String nomeArquivo = "termo-acordo-" + protocolo + "-v" + termo.getVersao() + ".pdf";
        return new PdfTermo(nomeArquivo, pdfBytes);
    }

    @Transactional
    public TermoAcordoResponse enviarTermoAssinado(
            Integer idTermo,
            MultipartFile arquivo,
            Authentication authentication
    ) {
        UsuarioAutenticado usuario = validarUsuarioParticipanteAutenticado(authentication);
        TermoComManifestacao registro = buscarTermoDaEmpresa(idTermo, usuario.usuario().getIdEmpresa());
        Manifestacao manifestacao = registro.manifestacao();
        validarAcessoParticipante(usuario, manifestacao);

        if (Boolean.TRUE.equals(manifestacao.getAnonimo())) {
            throw new TermoAcordoException(
                    HttpStatus.CONFLICT,
                    "Reclamações anônimas não possuem termo de acordo."
            );
        }

        TermoAcordo termo = registro.termo();
        if (termo.getStatusTermo() != StatusTermoAcordo.EMITIDO) {
            throw new TermoAcordoException(
                    HttpStatus.CONFLICT,
                    "O termo de acordo precisa estar emitido para receber o PDF assinado."
            );
        }

        if (termo.getIdAnexoPdf() != null) {
            throw new TermoAcordoException(
                    HttpStatus.CONFLICT,
                    "O termo de acordo já foi assinado por ambas as partes e concluído."
            );
        }

        if (!manifestacaoAguardandoAssinatura(manifestacao)) {
            throw new TermoAcordoException(
                    HttpStatus.CONFLICT,
                    "A manifestação não está aguardando assinatura do termo."
            );
        }

        if (anexoService == null) {
            throw new IllegalStateException("Serviço de anexos indisponível.");
        }

        boolean usuarioJaAssinou = TermoAcordoResponse.de(termo, manifestacao).idAnexoPdfUsuario() != null;

        if (!usuarioJaAssinou) {
            // Etapa 1: Solicitante assina primeiro. Equipe fica bloqueada até o envio do usuário.
            if (usuario.ehEquipe()) {
                throw new TermoAcordoException(
                        HttpStatus.CONFLICT,
                        "Aguarde o solicitante baixar, assinar e enviar o termo primeiro antes da assinatura da empresa."
                );
            }

            ValidadorAssinaturaPdfService.AssinaturaPdfInfo infoAssinatura =
                    validadorAssinaturaPdfService.validar(arquivo, 1);

            Anexo anexoUsuario = anexoService.salvar(manifestacao, arquivo);
            registrarAssinaturaNosDados(manifestacao, "Usuario", anexoUsuario.getIdAnexo(), infoAssinatura);
            manifestacaoRepository.save(manifestacao);

            return TermoAcordoResponse.de(termo, manifestacao);
        }

        // Etapa 2 ("bounce back"): agora é a vez da Equipe/Admin baixar o PDF assinado pelo solicitante,
        // adicionar a 2ª assinatura digital e devolver para validação e conclusão.
        if (!usuario.ehEquipe()) {
            throw new TermoAcordoException(
                    HttpStatus.CONFLICT,
                    "Sua assinatura já foi registrada. O documento agora aguarda a assinatura da empresa."
            );
        }

        ValidadorAssinaturaPdfService.AssinaturaPdfInfo infoAssinaturaEquipe =
                validadorAssinaturaPdfService.validar(arquivo, 2);

        Anexo anexoFinal = anexoService.salvar(manifestacao, arquivo);
        termo.vincularAnexoPdf(anexoFinal.getIdAnexo());
        TermoAcordo termoAtualizado = salvarComTratamentoDeIntegridade(termo);

        registrarAssinaturaNosDados(manifestacao, "Equipe", null, infoAssinaturaEquipe);
        manifestacao.setStatus(STATUS_MANIFESTACAO_RESOLVIDA);
        manifestacaoRepository.save(manifestacao);

        return TermoAcordoResponse.de(termoAtualizado, manifestacao);
    }

    private void registrarAssinaturaNosDados(
            Manifestacao manifestacao,
            String papel,
            Integer idAnexoUsuario,
            ValidadorAssinaturaPdfService.AssinaturaPdfInfo info
    ) {
        ObjectNode root;
        String atual = manifestacao.getDadosEstruturados();
        if (atual != null && !atual.isBlank()) {
            try {
                JsonNode parsed = JSON.readTree(atual);
                root = parsed.isObject() ? (ObjectNode) parsed : JSON.createObjectNode();
            } catch (JacksonException ex) {
                root = JSON.createObjectNode();
            }
        } else {
            root = JSON.createObjectNode();
        }

        if (idAnexoUsuario != null) {
            root.put("idAnexoPdfUsuario", idAnexoUsuario);
        }
        if (info != null && info.assinante() != null && !info.assinante().isBlank()) {
            root.put("assinante" + papel, info.assinante());
        }
        root.put("assinado" + papel + "Em", OffsetDateTime.now(ZoneOffset.UTC).toString());
        manifestacao.setDadosEstruturados(JSON.writeValueAsString(root));
    }

    @Transactional
    public TermoAcordoResponse atualizarRascunho(
            Integer idTermo,
            AtualizarTermoAcordoRequest request,
            Authentication authentication
    ) {
        Usuario usuario = validarUsuarioEquipeAutenticado(authentication);
        String conteudoLimpo = validarConteudo(request.conteudo());

        TermoComManifestacao registro = buscarTermoDaEmpresa(idTermo, usuario.getIdEmpresa());
        TermoAcordo termo = registro.termo();

        if (termo.getStatusTermo() == StatusTermoAcordo.EMITIDO) {
            throw new TermoAcordoException(
                    HttpStatus.CONFLICT,
                    "O texto de um termo emitido não pode ser alterado. Crie uma nova versão."
            );
        }

        if (termo.getStatusTermo() == StatusTermoAcordo.CANCELADO) {
            throw new TermoAcordoException(
                    HttpStatus.CONFLICT,
                    "Um termo cancelado não pode ser alterado."
            );
        }

        termo.atualizarConteudoRascunho(conteudoLimpo);
        TermoAcordo atualizado = salvarComTratamentoDeIntegridade(termo);

        return TermoAcordoResponse.de(atualizado, registro.manifestacao());
    }

    @Transactional
    public TermoAcordoResponse emitir(
            Integer idTermo,
            Authentication authentication
    ) {
        Usuario usuario = validarUsuarioEquipeAutenticado(authentication);
        TermoComManifestacao registro = buscarTermoDaEmpresa(idTermo, usuario.getIdEmpresa());
        TermoAcordo termo = registro.termo();

        if (termo.getStatusTermo() == StatusTermoAcordo.EMITIDO) {
            throw new TermoAcordoException(
                    HttpStatus.CONFLICT,
                    "Este termo de acordo já foi emitido."
            );
        }

        if (termo.getStatusTermo() == StatusTermoAcordo.CANCELADO) {
            throw new TermoAcordoException(
                    HttpStatus.CONFLICT,
                    "Não é possível emitir um termo de acordo cancelado."
            );
        }

        Manifestacao manifestacao = registro.manifestacao();
        travarEValidarPropostaElegivel(termo.getIdProposta(), manifestacao);

        if (termoAcordoRepository.existsByIdPropostaAndStatusTermo(
                termo.getIdProposta(),
                StatusTermoAcordo.EMITIDO
        )) {
            throw new TermoAcordoException(
                    HttpStatus.CONFLICT,
                    "Já existe um termo de acordo emitido para esta proposta. Cancele o termo vigente antes de emitir uma nova versão."
            );
        }

        validarConteudo(termo.getConteudo());
        termo.emitir();

        TermoAcordo emitido = salvarComTratamentoDeIntegridade(termo);
        return TermoAcordoResponse.de(emitido, manifestacao);
    }

    @Transactional
    public TermoAcordoResponse cancelar(
            Integer idTermo,
            Authentication authentication
    ) {
        Usuario usuario = validarUsuarioEquipeAutenticado(authentication);
        TermoComManifestacao registro = buscarTermoDaEmpresa(idTermo, usuario.getIdEmpresa());
        TermoAcordo termo = registro.termo();

        if (termo.getStatusTermo() == StatusTermoAcordo.CANCELADO) {
            throw new TermoAcordoException(
                    HttpStatus.CONFLICT,
                    "Este termo de acordo já está cancelado."
            );
        }

        termo.cancelar();

        TermoAcordo cancelado = salvarComTratamentoDeIntegridade(termo);
        return TermoAcordoResponse.de(cancelado, registro.manifestacao());
    }

    @Transactional
    public void excluirRascunho(
            Integer idTermo,
            Authentication authentication
    ) {
        Usuario usuario = validarUsuarioEquipeAutenticado(authentication);
        TermoComManifestacao registro = buscarTermoDaEmpresa(idTermo, usuario.getIdEmpresa());
        TermoAcordo termo = registro.termo();

        if (termo.getStatusTermo() != StatusTermoAcordo.RASCUNHO) {
            throw new TermoAcordoException(
                    HttpStatus.CONFLICT,
                    "Termos emitidos ou cancelados não podem ser excluídos."
            );
        }

        try {
            termoAcordoRepository.delete(termo);
            termoAcordoRepository.flush();
        } catch (DataIntegrityViolationException | JpaSystemException ex) {
            throw new TermoAcordoException(
                    HttpStatus.CONFLICT,
                    "Não foi possível excluir o termo de acordo devido às regras de integridade.",
                    ex
            );
        }
    }

    @Transactional
    public TermoAcordoResponse criarNovaVersao(
            Integer idTermoBase,
            CriarVersaoTermoAcordoRequest request,
            Authentication authentication
    ) {
        Usuario usuario = validarUsuarioEquipeAutenticado(authentication);
        TermoComManifestacao registro = buscarTermoDaEmpresa(idTermoBase, usuario.getIdEmpresa());
        TermoAcordo termoBase = registro.termo();
        Manifestacao manifestacao = registro.manifestacao();

        String conteudoNovo;
        if (request != null && request.conteudo() != null) {
            conteudoNovo = validarConteudo(request.conteudo());
        } else {
            conteudoNovo = validarConteudo(termoBase.getConteudo());
        }

        travarEValidarPropostaElegivel(termoBase.getIdProposta(), manifestacao);

        TermoAcordo novaVersao = criarProximaVersaoJaTravada(
                termoBase.getIdProposta(),
                manifestacao.getIdManifestacao(),
                conteudoNovo
        );

        return TermoAcordoResponse.de(novaVersao, manifestacao);
    }

    private Proposta_solucao travarEValidarPropostaElegivel(
            Integer idProposta,
            Manifestacao manifestacao
    ) {
        // Adquire o lock pessimista antes de ler a proposta no JPA para eliminar janela TOCTOU.
        // Como a manifestação já pertence à empresa autenticada, este filtro só trava propostas dessa empresa.
        Optional<Integer> propostaTravada = termoAcordoRepository.travarPropostaParaVersionamento(
                idProposta,
                manifestacao.getIdManifestacao()
        );

        if (propostaTravada.isEmpty()) {
            // Diferencia 404 (inexistente ou de outra empresa) de 400 (outra manifestação da mesma empresa).
            validarPropostaVinculada(idProposta, manifestacao);
            throw new TermoAcordoException(
                    HttpStatus.NOT_FOUND,
                    "Proposta de solução não encontrada para a manifestação informada."
            );
        }

        Proposta_solucao proposta = validarPropostaVinculada(idProposta, manifestacao);
        validarElegibilidadeParaTermo(manifestacao, proposta);
        return proposta;
    }

    private void validarElegibilidadeParaTermo(
            Manifestacao manifestacao,
            Proposta_solucao proposta
    ) {
        if (Boolean.TRUE.equals(manifestacao.getAnonimo())) {
            throw new TermoAcordoException(
                    HttpStatus.CONFLICT,
                    "Reclamações anônimas não podem gerar termo de acordo."
            );
        }

        if (!manifestacaoResolvida(manifestacao)) {
            throw new TermoAcordoException(
                    HttpStatus.CONFLICT,
                    "O termo de acordo só pode ser gerado, versionado ou emitido para uma manifestação resolvida."
            );
        }

        if ("RECUSADA".equalsIgnoreCase(proposta.getStatusProposta())) {
            throw new TermoAcordoException(
                    HttpStatus.CONFLICT,
                    "Não é possível operar termo de acordo para uma proposta recusada."
            );
        }

        if (!propostaEfetiva(proposta)) {
            throw new TermoAcordoException(
                    HttpStatus.CONFLICT,
                    "A proposta de solução precisa estar aceita ou concluída para formalizar um termo de acordo."
            );
        }
    }

    private String gerarConteudoFormal(Manifestacao manifestacao, Proposta_solucao proposta) {
        String nomeEmpresa = buscarNomeEmpresa(manifestacao.getIdEmpresa());
        String nomeSolicitante = buscarNomeSolicitante(manifestacao);
        return GeradorConteudoTermoAcordo.gerar(manifestacao, proposta, nomeEmpresa, nomeSolicitante);
    }

    private String buscarNomeEmpresa(Integer idEmpresa) {
        if (jdbcTemplate == null || idEmpresa == null) {
            return null;
        }
        try {
            return jdbcTemplate.query(
                    "SELECT nome_empresa FROM public.empresas WHERE id_empresa = ?",
                    rs -> rs.next() ? rs.getString("nome_empresa") : null,
                    idEmpresa
            );
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private String buscarNomeSolicitante(Manifestacao manifestacao) {
        if (manifestacao == null
                || Boolean.TRUE.equals(manifestacao.getAnonimo())
                || manifestacao.getIdSolicitante() == null) {
            return null;
        }
        return usuarioRepository.findById(manifestacao.getIdSolicitante())
                .filter(u -> Objects.equals(u.getIdEmpresa(), manifestacao.getIdEmpresa()))
                .map(Usuario::getNomeUsuario)
                .filter(n -> !n.isBlank())
                .orElse(null);
    }

    private Proposta_solucao selecionarPropostaEfetivaDaManifestacao(Manifestacao manifestacao) {
        List<Proposta_solucao> propostas = propostaRepository
                .findByManifestacao_IdManifestacao(manifestacao.getIdManifestacao());

        return propostas.stream()
                .filter(this::propostaEfetiva)
                .max(Comparator
                        .comparingInt((Proposta_solucao p) -> "ACEITA".equalsIgnoreCase(p.getStatusProposta()) ? 2 : 1)
                        .thenComparing(
                                p -> p.getAtualizadoEm() != null ? p.getAtualizadoEm() : p.getCriadoEm(),
                                Comparator.nullsFirst(Comparator.naturalOrder())
                        )
                        .thenComparing(
                                Proposta_solucao::getIdProposta,
                                Comparator.nullsFirst(Comparator.naturalOrder())
                        ))
                .orElseThrow(() -> new TermoAcordoException(
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        "A manifestação resolvida não possui proposta de solução aceita ou concluída vinculada para gerar o termo de acordo."
                ));
    }

    private boolean manifestacaoAguardandoAssinatura(Manifestacao manifestacao) {
        return manifestacao != null
                && manifestacao.getStatus() != null
                && STATUS_MANIFESTACAO_AGUARDANDO_ASSINATURA.equalsIgnoreCase(manifestacao.getStatus().trim());
    }

    private boolean manifestacaoResolvida(Manifestacao manifestacao) {
        return manifestacao != null
                && manifestacao.getStatus() != null
                && STATUS_MANIFESTACAO_RESOLVIDA.equalsIgnoreCase(manifestacao.getStatus().trim());
    }

    private boolean propostaEfetiva(Proposta_solucao proposta) {
        if (proposta == null || proposta.getStatusProposta() == null) {
            return false;
        }
        String statusNormalizado = proposta.getStatusProposta().trim().toUpperCase(Locale.ROOT);
        return STATUS_PROPOSTA_EFETIVA.contains(statusNormalizado);
    }

    private TermoAcordo criarProximaVersaoJaTravada(
            Integer idProposta,
            Integer idManifestacao,
            String conteudoLimpo
    ) {
        Integer ultimaVersao = termoAcordoRepository.findMaxVersaoByIdProposta(idProposta);
        int proximaVersao = (ultimaVersao == null || ultimaVersao < 0 ? 0 : ultimaVersao) + 1;

        TermoAcordo novoTermo = new TermoAcordo(
                idProposta,
                idManifestacao,
                proximaVersao,
                conteudoLimpo
        );

        return salvarComTratamentoDeIntegridade(novoTermo);
    }

    private TermoAcordo salvarComTratamentoDeIntegridade(TermoAcordo termo) {
        try {
            return termoAcordoRepository.saveAndFlush(termo);
        } catch (DataIntegrityViolationException | JpaSystemException ex) {
            throw new TermoAcordoException(
                    HttpStatus.CONFLICT,
                    "Conflito de integridade ao salvar o termo de acordo. Verifique a versão ou o vínculo com a proposta.",
                    ex
            );
        }
    }

    private Usuario validarUsuarioEquipeAutenticado(Authentication authentication) {
        return validarUsuarioComPerfis(
                authentication,
                PERFIS_AUTORIZADOS_SESSAO,
                PERFIS_AUTORIZADOS_BANCO,
                "Autenticação obrigatória para gerenciar termos de acordo.",
                "Você não tem permissão para gerenciar termos de acordo."
        ).usuario();
    }

    private UsuarioAutenticado validarUsuarioParticipanteAutenticado(Authentication authentication) {
        return validarUsuarioComPerfis(
                authentication,
                PERFIS_LEITURA_TERMO_SESSAO,
                PERFIS_LEITURA_TERMO_BANCO,
                "Autenticação obrigatória para acessar o termo de acordo.",
                "Você não tem permissão para acessar este termo de acordo."
        );
    }

    private void validarAcessoParticipante(UsuarioAutenticado autenticado, Manifestacao manifestacao) {
        if (autenticado.ehEquipe()) {
            return;
        }
        if (!Objects.equals(autenticado.usuario().getIdUsuario(), manifestacao.getIdSolicitante())) {
            throw new TermoAcordoException(
                    HttpStatus.FORBIDDEN,
                    "Você não tem permissão para acessar o termo de acordo desta manifestação."
            );
        }
    }

    private UsuarioAutenticado validarUsuarioComPerfis(
            Authentication authentication,
            Set<String> perfisSessao,
            Set<String> perfisBanco,
            String msgNaoAutenticado,
            String msgSemPermissao
    ) {
        if (authentication == null
                || authentication instanceof AnonymousAuthenticationToken
                || !authentication.isAuthenticated()) {
            throw new TermoAcordoException(HttpStatus.UNAUTHORIZED, msgNaoAutenticado);
        }

        boolean possuiPerfilAutorizado = authentication.getAuthorities() != null
                && authentication.getAuthorities().stream()
                .anyMatch(authority -> perfisSessao.contains(authority.getAuthority()));

        if (!possuiPerfilAutorizado) {
            throw new TermoAcordoException(HttpStatus.FORBIDDEN, msgSemPermissao);
        }

        String principal = authentication.getName();
        if (principal == null || principal.isBlank()) {
            throw new TermoAcordoException(
                    HttpStatus.UNAUTHORIZED,
                    "Sessão inválida. Faça login novamente."
            );
        }

        // Padrão da sessão ODRCON: "idEmpresa:idUsuario" (ver AuthController).
        String[] identificacao = principal.split(":", -1);
        if (identificacao.length != 2) {
            throw new TermoAcordoException(
                    HttpStatus.UNAUTHORIZED,
                    "Sessão inválida. Faça login novamente."
            );
        }

        Integer idEmpresaSessao;
        Integer idUsuarioSessao;
        try {
            idEmpresaSessao = Integer.valueOf(identificacao[0]);
            idUsuarioSessao = Integer.valueOf(identificacao[1]);
        } catch (NumberFormatException ex) {
            throw new TermoAcordoException(
                    HttpStatus.UNAUTHORIZED,
                    "Sessão inválida. Faça login novamente."
            );
        }

        Usuario usuario = usuarioRepository.findById(idUsuarioSessao)
                .filter(u -> idEmpresaSessao.equals(u.getIdEmpresa()))
                .filter(u -> Boolean.TRUE.equals(u.getAtivo()))
                .orElseThrow(() -> new TermoAcordoException(
                        HttpStatus.UNAUTHORIZED,
                        "Sessão inválida ou usuário inativo."
                ));

        if (usuario.getPerfilUsuario() == null
                || !perfisBanco.contains(usuario.getPerfilUsuario())) {
            throw new TermoAcordoException(HttpStatus.FORBIDDEN, msgSemPermissao);
        }

        boolean ehEquipe = PERFIS_AUTORIZADOS_BANCO.contains(usuario.getPerfilUsuario());
        return new UsuarioAutenticado(usuario, ehEquipe);
    }

    private record UsuarioAutenticado(Usuario usuario, boolean ehEquipe) {}

    private Manifestacao buscarManifestacaoDaEmpresa(Integer idManifestacao, Integer idEmpresa) {
        // Devolve 404 mesmo se a manifestação existir em outra empresa para evitar enumeração.
        return manifestacaoRepository.findById(idManifestacao)
                .filter(manifestacao -> Objects.equals(idEmpresa, manifestacao.getIdEmpresa()))
                .orElseThrow(() -> new TermoAcordoException(
                        HttpStatus.NOT_FOUND,
                        "Manifestação não encontrada."
                ));
    }

    private Proposta_solucao validarPropostaVinculada(Integer idProposta, Manifestacao manifestacao) {
        Proposta_solucao proposta = propostaRepository.findById(idProposta)
                .orElseThrow(() -> new TermoAcordoException(
                        HttpStatus.NOT_FOUND,
                        "Proposta de solução não encontrada."
                ));

        Manifestacao manifestacaoDaProposta = proposta.getManifestacao();
        if (manifestacaoDaProposta == null
                || !Objects.equals(manifestacao.getIdEmpresa(), manifestacaoDaProposta.getIdEmpresa())) {
            throw new TermoAcordoException(
                    HttpStatus.NOT_FOUND,
                    "Proposta de solução não encontrada."
            );
        }

        if (!Objects.equals(manifestacao.getIdManifestacao(), manifestacaoDaProposta.getIdManifestacao())) {
            throw new TermoAcordoException(
                    HttpStatus.BAD_REQUEST,
                    "A proposta de solução informada não pertence à manifestação especificada."
            );
        }

        return proposta;
    }

    private TermoComManifestacao buscarTermoDaEmpresa(Integer idTermo, Integer idEmpresa) {
        TermoAcordo termo = termoAcordoRepository.findById(idTermo)
                .orElseThrow(() -> new TermoAcordoException(
                        HttpStatus.NOT_FOUND,
                        "Termo de acordo não encontrado."
                ));

        Manifestacao manifestacao = manifestacaoRepository.findById(termo.getIdManifestacao())
                .filter(m -> Objects.equals(idEmpresa, m.getIdEmpresa()))
                .orElseThrow(() -> new TermoAcordoException(
                        HttpStatus.NOT_FOUND,
                        "Termo de acordo não encontrado."
                ));

        return new TermoComManifestacao(termo, manifestacao);
    }

    private String validarConteudo(String conteudo) {
        if (conteudo == null || conteudo.isBlank()) {
            throw new TermoAcordoException(
                    HttpStatus.BAD_REQUEST,
                    "O conteúdo do termo de acordo é obrigatório."
            );
        }

        String limpo = conteudo.trim();
        if (limpo.length() > TAMANHO_MAXIMO_CONTEUDO) {
            throw new TermoAcordoException(
                    HttpStatus.BAD_REQUEST,
                    "O conteúdo do termo de acordo deve ter no máximo 20000 caracteres."
            );
        }

        return limpo;
    }

    private record TermoComManifestacao(TermoAcordo termo, Manifestacao manifestacao) {}
}
