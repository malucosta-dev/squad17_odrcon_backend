package com.auditoria.backend.termoacordo;

import com.auditoria.backend.auth.Usuario;
import com.auditoria.backend.auth.UsuarioRepository;
import com.auditoria.backend.manifestacao.Manifestacao;
import com.auditoria.backend.manifestacao.ManifestacaoRepository;
import com.auditoria.backend.solucao.Proposta_solucao;
import com.auditoria.backend.solucao.Proposta_solucaoRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.orm.jpa.JpaSystemException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

@Service
public class TermoAcordoService {

    private static final String STATUS_MANIFESTACAO_AGUARDANDO_ASSINATURA = "AGUARDANDO_ASSINATURA";
    private static final String STATUS_MANIFESTACAO_RESOLVIDA = "RESOLVIDA";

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

    private static final int TAMANHO_MAXIMO_CONTEUDO = 20_000;

    private final TermoAcordoRepository termoAcordoRepository;
    private final ManifestacaoRepository manifestacaoRepository;
    private final Proposta_solucaoRepository propostaRepository;
    private final UsuarioRepository usuarioRepository;

    public TermoAcordoService(
            TermoAcordoRepository termoAcordoRepository,
            ManifestacaoRepository manifestacaoRepository,
            Proposta_solucaoRepository propostaRepository,
            UsuarioRepository usuarioRepository
    ) {
        this.termoAcordoRepository = termoAcordoRepository;
        this.manifestacaoRepository = manifestacaoRepository;
        this.propostaRepository = propostaRepository;
        this.usuarioRepository = usuarioRepository;
    }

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

        if (!manifestacaoElegivelParaTermo(manifestacao)) {
            throw new TermoAcordoException(
                    HttpStatus.CONFLICT,
                    "O termo de acordo só pode ser gerado para uma manifestação em AGUARDANDO_ASSINATURA ou RESOLVIDA."
            );
        }

        Integer idPropostaAlvo = idPropostaOpcional != null
                ? idPropostaOpcional
                : selecionarPropostaEfetivaDaManifestacao(manifestacao).getIdProposta();

        Proposta_solucao propostaEfetiva = travarEValidarPropostaElegivel(
                idPropostaAlvo,
                manifestacao
        );

        if (termoAcordoRepository.existsByIdPropostaAndStatusTermo(
                propostaEfetiva.getIdProposta(),
                StatusTermoAcordo.RASCUNHO
        )) {
            throw new TermoAcordoException(
                    HttpStatus.CONFLICT,
                    "Já existe um termo de acordo em rascunho para esta proposta."
            );
        }

        if (termoAcordoRepository.existsByIdPropostaAndStatusTermo(
                propostaEfetiva.getIdProposta(),
                StatusTermoAcordo.EMITIDO
        )) {
            throw new TermoAcordoException(
                    HttpStatus.CONFLICT,
                    "Já existe um termo de acordo emitido para esta proposta. Crie uma nova versão a partir do termo existente."
            );
        }

        String conteudoGerado = validarConteudo(
                GeradorConteudoTermoAcordo.gerar(manifestacao, propostaEfetiva)
        );

        TermoAcordo salvo = criarProximaVersaoJaTravada(
                propostaEfetiva.getIdProposta(),
                manifestacao.getIdManifestacao(),
                conteudoGerado
        );

        return TermoAcordoResponse.de(salvo, manifestacao);
    }

    /**
     * Garante, de forma idempotente e dentro da mesma transação de transição de status,
     * a existência de um Termo de Acordo com status final EMITIDO sempre que a manifestação
     * entra em AGUARDANDO_ASSINATURA por qualquer fluxo do backend.
     *
     * Se {@code propostaOpcional} não for informada pelo chamador, localiza automaticamente
     * a proposta efetiva aceita vinculada à manifestação (considerando inclusive
     * {@code manifestacao.desejaAcordoNosDados()}).
     *
     * Respeita integralmente a trigger PostgreSQL trg_controlar_termo_acordo:
     * 1) INSERT inicial em RASCUNHO (obrigatório na trigger BEFORE INSERT);
     * 2) UPDATE imediato para EMITIDO na mesma transação (preenche emitido_em via trigger).
     *
     * Não modifica retroativamente termos já existentes. Qualquer falha lança
     * TermoAcordoException (RuntimeException), provocando rollback integral da transação.
     */
    @Transactional
    public TermoAcordoResponse garantirTermoEmitidoParaTransicaoAguardandoAssinatura(
            Manifestacao manifestacao,
            Proposta_solucao propostaOpcional
    ) {
        if (manifestacao == null || manifestacao.getIdManifestacao() == null) {
            throw new TermoAcordoException(
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "Dados insuficientes para gerar automaticamente o termo de acordo."
            );
        }

        if (!manifestacaoAguardandoAssinatura(manifestacao)) {
            throw new TermoAcordoException(
                    HttpStatus.CONFLICT,
                    "A emissão automática na transição exige que a manifestação esteja em AGUARDANDO_ASSINATURA."
            );
        }

        Proposta_solucao proposta;
        if (propostaOpcional != null) {
            if (propostaOpcional.getIdProposta() == null) {
                throw new TermoAcordoException(
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        "Dados insuficientes para gerar automaticamente o termo de acordo."
                );
            }
            Manifestacao manifestacaoDaProposta = propostaOpcional.getManifestacao();
            if (manifestacaoDaProposta == null
                    || !Objects.equals(manifestacao.getIdManifestacao(), manifestacaoDaProposta.getIdManifestacao())
                    || !Objects.equals(manifestacao.getIdEmpresa(), manifestacaoDaProposta.getIdEmpresa())) {
                throw new TermoAcordoException(
                        HttpStatus.BAD_REQUEST,
                        "A proposta aceita não pertence à manifestação informada."
                );
            }
            proposta = propostaOpcional;
        } else {
            proposta = selecionarPropostaEfetivaDaManifestacao(manifestacao);
        }

        if (!"ACEITA".equalsIgnoreCase(proposta.getStatusProposta())
                || !possuiInteresseEmAcordo(manifestacao, proposta)) {
            throw new TermoAcordoException(
                    HttpStatus.CONFLICT,
                    "A emissão automática na transição para AGUARDANDO_ASSINATURA exige proposta ACEITA e interesse em acordo."
            );
        }

        termoAcordoRepository.travarPropostaParaVersionamento(
                proposta.getIdProposta(),
                manifestacao.getIdManifestacao()
        ).orElseThrow(() -> new TermoAcordoException(
                HttpStatus.NOT_FOUND,
                "Proposta de solução não encontrada para a manifestação informada."
        ));

        // Idempotência sob lock pessimista:
        // - Se já existir termo EMITIDO, preserva esse termo e não duplica.
        // - Se existir apenas RASCUNHO ou CANCELADO, preserva-o sem modificar retroativamente
        //   e falha com 409 Conflict (provocando rollback da transição).
        Optional<TermoAcordo> emitidoExistente = termoAcordoRepository
                .findFirstByIdPropostaAndStatusTermoOrderByVersaoDesc(
                        proposta.getIdProposta(),
                        StatusTermoAcordo.EMITIDO
                );
        if (emitidoExistente.isPresent()) {
            return TermoAcordoResponse.de(emitidoExistente.get(), manifestacao);
        }

        Optional<TermoAcordo> existenteNaoEmitido = termoAcordoRepository
                .findFirstByIdPropostaOrderByVersaoDesc(proposta.getIdProposta());
        if (existenteNaoEmitido.isPresent()) {
            throw new TermoAcordoException(
                    HttpStatus.CONFLICT,
                    "Já existe um termo de acordo com status "
                            + existenteNaoEmitido.get().getStatusTermo()
                            + " para esta proposta. Não é possível emitir automaticamente sem revisão."
            );
        }

        String conteudoGerado = validarConteudo(
                GeradorConteudoTermoAcordo.gerar(manifestacao, proposta)
        );

        // Passo 1 (INSERT): trigger PostgreSQL exige que todo novo termo inicie como RASCUNHO.
        TermoAcordo rascunhoSalvo = criarProximaVersaoJaTravada(
                proposta.getIdProposta(),
                manifestacao.getIdManifestacao(),
                conteudoGerado
        );

        // Passo 2 (UPDATE na mesma transação): promove para EMITIDO e aciona emitido_em na trigger.
        rascunhoSalvo.emitir();
        TermoAcordo emitido = salvarComTratamentoDeIntegridade(rascunhoSalvo);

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
        Usuario usuario = validarUsuarioEquipeAutenticado(authentication);
        Manifestacao manifestacao = buscarManifestacaoDaEmpresa(
                idManifestacao,
                usuario.getIdEmpresa()
        );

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
        if (!manifestacaoElegivelParaTermo(manifestacao)) {
            throw new TermoAcordoException(
                    HttpStatus.CONFLICT,
                    "O termo de acordo só pode ser gerado, versionado ou emitido para uma manifestação em AGUARDANDO_ASSINATURA ou RESOLVIDA."
            );
        }

        if ("RECUSADA".equalsIgnoreCase(proposta.getStatusProposta())) {
            throw new TermoAcordoException(
                    HttpStatus.CONFLICT,
                    "Não é possível operar termo de acordo para uma proposta recusada."
            );
        }

        if (manifestacaoAguardandoAssinatura(manifestacao)) {
            if (!possuiInteresseEmAcordo(manifestacao, proposta)) {
                throw new TermoAcordoException(
                        HttpStatus.CONFLICT,
                        "A manifestação ou a proposta vinculada precisa prever acordo para formalizar o termo em AGUARDANDO_ASSINATURA."
                );
            }

            if (!"ACEITA".equalsIgnoreCase(proposta.getStatusProposta())) {
                throw new TermoAcordoException(
                        HttpStatus.CONFLICT,
                        "A proposta de solução precisa estar aceita para formalizar um termo de acordo."
                );
            }
            return;
        }

        if (!propostaEfetiva(proposta)) {
            throw new TermoAcordoException(
                    HttpStatus.CONFLICT,
                    "A proposta de solução precisa estar aceita ou concluída para formalizar um termo de acordo."
            );
        }
    }

    private Proposta_solucao selecionarPropostaEfetivaDaManifestacao(Manifestacao manifestacao) {
        List<Proposta_solucao> propostas = propostaRepository
                .findByManifestacao_IdManifestacao(manifestacao.getIdManifestacao());

        boolean aguardandoAssinatura = manifestacaoAguardandoAssinatura(manifestacao);
        boolean manifestacaoComAcordo = manifestacao.desejaAcordoNosDados()
                || propostas.stream().anyMatch(p -> Boolean.TRUE.equals(p.getDesejaAcordo()));

        return propostas.stream()
                .filter(p -> aguardandoAssinatura
                        ? ("ACEITA".equalsIgnoreCase(p.getStatusProposta())
                                && (Boolean.TRUE.equals(p.getDesejaAcordo()) || manifestacaoComAcordo))
                        : propostaEfetiva(p))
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
                        aguardandoAssinatura
                                ? "A manifestação em AGUARDANDO_ASSINATURA não possui proposta aceita com interesse em acordo vinculada para gerar o termo."
                                : "A manifestação resolvida não possui proposta de solução aceita ou concluída vinculada para gerar o termo de acordo."
                ));
    }

    private boolean possuiInteresseEmAcordo(Manifestacao manifestacao, Proposta_solucao proposta) {
        if (Boolean.TRUE.equals(proposta.getDesejaAcordo())) {
            return true;
        }
        if (manifestacao != null && manifestacao.desejaAcordoNosDados()) {
            return true;
        }
        if (manifestacao == null || manifestacao.getIdManifestacao() == null) {
            return false;
        }
        return propostaRepository.findByManifestacao_IdManifestacao(manifestacao.getIdManifestacao())
                .stream()
                .anyMatch(p -> Boolean.TRUE.equals(p.getDesejaAcordo()));
    }

    private boolean manifestacaoElegivelParaTermo(Manifestacao manifestacao) {
        return manifestacaoAguardandoAssinatura(manifestacao) || manifestacaoResolvida(manifestacao);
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
        if (authentication == null
                || authentication instanceof AnonymousAuthenticationToken
                || !authentication.isAuthenticated()) {
            throw new TermoAcordoException(
                    HttpStatus.UNAUTHORIZED,
                    "Autenticação obrigatória para gerenciar termos de acordo."
            );
        }

        boolean possuiPerfilAutorizado = authentication.getAuthorities() != null
                && authentication.getAuthorities().stream()
                .anyMatch(authority -> PERFIS_AUTORIZADOS_SESSAO.contains(authority.getAuthority()));

        if (!possuiPerfilAutorizado) {
            throw new TermoAcordoException(
                    HttpStatus.FORBIDDEN,
                    "Você não tem permissão para gerenciar termos de acordo."
            );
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
                || !PERFIS_AUTORIZADOS_BANCO.contains(usuario.getPerfilUsuario())) {
            throw new TermoAcordoException(
                    HttpStatus.FORBIDDEN,
                    "Você não tem permissão para gerenciar termos de acordo."
            );
        }

        return usuario;
    }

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
