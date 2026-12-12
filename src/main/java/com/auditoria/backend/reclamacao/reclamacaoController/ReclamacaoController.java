package com.auditoria.backend.reclamacao.reclamacaoController;

import com.auditoria.backend.anexo.AnexoRepository;
import com.auditoria.backend.anexo.AnexoService;
import com.auditoria.backend.auth.Usuario;
import com.auditoria.backend.auth.UsuarioRepository;
import com.auditoria.backend.manifestacao.Manifestacao;
import com.auditoria.backend.manifestacao.ManifestacaoAdminDTO;
import com.auditoria.backend.manifestacao.ManifestacaoRepository;
import com.auditoria.backend.reclamacao.reclamacaoDTO.ReclamacaoFormDTO;
import com.auditoria.backend.reclamacao.reclamacaoService.DuplicidadeService;
import com.auditoria.backend.solucao.Proposta_solucao;
import com.auditoria.backend.solucao.Proposta_solucaoRepository;
import jakarta.transaction.Transactional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.auditoria.backend.manifestacao.ManifestacaoResumoDTO;
import org.springframework.security.authentication.AnonymousAuthenticationToken;

import static com.auditoria.backend.solucao.SolucaoController.PERFIS_EQUIPE;

@RestController
@RequestMapping("/api/reclamacao")
@CrossOrigin(origins = "http://localhost:5173")
public class ReclamacaoController {
    private static final SecureRandom RANDOM = new SecureRandom();

    @Autowired
    private ManifestacaoRepository manifestacaoRepository;

    @Autowired
    private Proposta_solucaoRepository solucaoRepository;

    @Autowired
    private UsuarioRepository usuarioRepository;

    @Autowired
    private AnexoService anexoService;

    @Autowired
    private AnexoRepository anexoRepository;

    private final DuplicidadeService duplicidadeService;

    public ReclamacaoController(DuplicidadeService duplicidadeService) {
        this.duplicidadeService = duplicidadeService;
    }

    @PostMapping
    @Transactional
    public ResponseEntity<?> fazerReclamacao(
            @ModelAttribute ReclamacaoFormDTO form,
            Authentication authentication
    ) {
        if (form.isAnonimo() == null) {
            return ResponseEntity.badRequest().body("Informe se o envio é anônimo.");
        }

        boolean anonimo = Boolean.TRUE.equals(form.isAnonimo());
        Integer idEmpresa = form.idEmpresa();
        Integer idUnidade = form.idUnidade();
        Integer idSolicitante = null;

        if (!anonimo) {
            if (authentication == null
                    || authentication instanceof AnonymousAuthenticationToken
                    || !authentication.isAuthenticated()) {
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .body("Faça login para enviar uma reclamação identificada.");
            }

            // A sessão da ODRCON identifica o usuário como empresa:usuario.
            String[] identificacao = authentication.getName().split(":", -1);
            if (identificacao.length != 2) {
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .body("Sessão inválida. Faça login novamente.");
            }

            Integer idEmpresaSessao;
            Integer idUsuarioSessao;
            try {
                idEmpresaSessao = Integer.valueOf(identificacao[0]);
                idUsuarioSessao = Integer.valueOf(identificacao[1]);
            } catch (NumberFormatException exception) {
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .body("Sessão inválida. Faça login novamente.");
            }

            Optional<Usuario> usuarioOpt = usuarioRepository.findById(idUsuarioSessao)
                    .filter(usuario -> idEmpresaSessao.equals(usuario.getIdEmpresa()))
                    .filter(usuario -> Boolean.TRUE.equals(usuario.getAtivo()));

            if (usuarioOpt.isEmpty()) {
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .body("Sessão inválida. Faça login novamente.");
            }

            Usuario usuario = usuarioOpt.get();
            idEmpresa = usuario.getIdEmpresa();
            idUnidade = form.idUnidade() != null ? form.idUnidade() : usuario.getIdUnidade();
            idSolicitante = usuario.getIdUsuario();
        }

        if (idEmpresa == null || idEmpresa <= 0) {
            return ResponseEntity.badRequest().body("Selecione uma empresa válida.");
        }

        if (form.reclamacao() == null || form.reclamacao().isBlank()) {
            return ResponseEntity.badRequest().body("Informe a descrição da reclamação.");
        }

        boolean temSolucao = Boolean.TRUE.equals(form.hasSolucao());
        // Regra de domínio: manifestações anônimas não podem formalizar termo de acordo.
        boolean desejaAcordo = !anonimo && Boolean.TRUE.equals(form.hasAcordo());
        if (temSolucao && (form.solucao() == null || form.solucao().isBlank())) {
            return ResponseEntity.badRequest().body("Informe a solução proposta.");
        }

        anexoService.validar(form.arquivo());
        duplicidadeService.validarERegistrar(form.reclamacao());

        String protocolo = Integer.toString(100_000_000 + RANDOM.nextInt(900_000_000));
        String dadosEstruturados = desejaAcordo ? "{\"desejaAcordo\":true}" : null;

        Manifestacao manifestacaoSalva = manifestacaoRepository.save(new Manifestacao(
                null,                         // idManifestacao
                idUnidade,                    // idUnidade
                idEmpresa,                    // idEmpresa
                idSolicitante,                // idSolicitante
                null,                         // idResponsavel
                "RECLAMACAO",                 // tipo
                "RECEBIDO",                   // status
                null,                         // prioridade
                form.reclamacao(),            // descricaoOriginal
                null,                         // descricaoTratada
                dadosEstruturados,            // dadosEstruturados
                null,                         // prazoResposta
                0,                            // nivelEscalonamento
                null,                         // avaliacaoResultado
                null,                         // avaliacaoNota
                null,                         // criadoEm
                null,                         // atualizadoEm
                "WEB",                        // canal
                protocolo,                    // protocoloUnico
                anonimo,                      // anonimo
                "PENDENTE",                   // statusProcessamento
                null                          // nivelGravidade
        ));

        anexoService.salvar(manifestacaoSalva, form.arquivo());

        if (temSolucao) {
            Proposta_solucao proposta = new Proposta_solucao(
                    null,
                    manifestacaoSalva,
                    form.solucao(),
                    desejaAcordo,
                    desejaAcordo ? "AGUARDANDO_ACORDO" : "PENDENTE",
                    null,
                    null
            );

            proposta.registrarAutoria(idSolicitante, "SOLICITANTE");
            solucaoRepository.save(proposta);
        }

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(Map.of("mensagem", "Reclamação criada com sucesso.", "protocolo", protocolo));
    }

    @GetMapping("/minhas")
    @Transactional
    public ResponseEntity<Object> minhasReclamacoes(Authentication authentication) {
        if (authentication == null
                || authentication instanceof AnonymousAuthenticationToken
                || !authentication.isAuthenticated()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        String[] partes = authentication.getName().split(":");
        if (partes.length != 2) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        try {
            Integer idEmpresa = Integer.valueOf(partes[0]);
            Integer idUsuario = Integer.valueOf(partes[1]);

            List<ManifestacaoAdminDTO> lista = manifestacaoRepository
                    .findByIdSolicitanteAndIdEmpresaOrderByCriadoEmDesc(idUsuario, idEmpresa)
                    .stream()
                    .map(this::toAdminDTO)
                    .toList();

            return ResponseEntity.ok(lista);
        } catch (NumberFormatException e) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
    }

    public record ProtocoloConsultaDTO(
            Integer idManifestacao,
            String protocoloUnico,
            String tipo,
            String status,
            String descricaoOriginal,
            Boolean anonimo,
            LocalDateTime criadoEm,
            boolean temPropostaPendente,
            boolean temAnexo,
            Boolean desejaAcordo,
            boolean podeInteragir
    ) {}

    @GetMapping("/protocolo/{codigo}")
    @Transactional
    public ResponseEntity<Object> procurarReclamacao(
            @PathVariable String codigo,
            Authentication authentication
    ) {
        Optional<Manifestacao> codigoOptional =
                manifestacaoRepository.findByProtocoloUnico(codigo);

        if (codigoOptional.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body("Protocolo não encontrado.");
        }

        Manifestacao manifestacao = codigoOptional.get();
        boolean podeInteragir = usuarioPodeInteragir(authentication, manifestacao);

        if (!podeInteragir) {
            return ResponseEntity.ok(new ProtocoloConsultaDTO(
                    manifestacao.getIdManifestacao(),
                    manifestacao.getProtocoloUnico(),
                    manifestacao.getTipo(),
                    manifestacao.getStatus(),
                    manifestacao.getDescricaoOriginal(),
                    manifestacao.getAnonimo(),
                    manifestacao.getCriadoEm(),
                    false,
                    false,
                    null,
                    false
            ));
        }

        ManifestacaoAdminDTO completo = toAdminDTO(manifestacao);
        return ResponseEntity.ok(new ProtocoloConsultaDTO(
                completo.idManifestacao(),
                completo.protocoloUnico(),
                completo.tipo(),
                completo.status(),
                completo.descricaoOriginal(),
                completo.anonimo(),
                completo.criadoEm(),
                completo.temPropostaPendente(),
                completo.temAnexo(),
                completo.desejaAcordo(),
                true
        ));
    }

    private boolean usuarioPodeInteragir(Authentication authentication, Manifestacao manifestacao) {
        if (authentication == null
                || authentication instanceof AnonymousAuthenticationToken
                || !authentication.isAuthenticated()) {
            return false;
        }

        String[] partes = authentication.getName().split(":", -1);
        if (partes.length != 2) {
            return false;
        }

        Integer idEmpresa;
        Integer idUsuario;
        try {
            idEmpresa = Integer.valueOf(partes[0]);
            idUsuario = Integer.valueOf(partes[1]);
        } catch (NumberFormatException e) {
            return false;
        }

        Optional<Usuario> usuarioOpt = usuarioRepository.findById(idUsuario)
                .filter(u -> Objects.equals(idEmpresa, u.getIdEmpresa()))
                .filter(u -> Boolean.TRUE.equals(u.getAtivo()));

        if (usuarioOpt.isEmpty()) {
            return false;
        }

        Usuario usuario = usuarioOpt.get();
        if (!Objects.equals(usuario.getIdEmpresa(), manifestacao.getIdEmpresa())) {
            return false;
        }

        boolean ehSolicitante = Objects.equals(usuario.getIdUsuario(), manifestacao.getIdSolicitante());
        boolean ehEquipe = authentication.getAuthorities().stream()
                .anyMatch(a -> PERFIS_EQUIPE.contains(a.getAuthority()));
        return ehSolicitante || ehEquipe;
    }

    /**
     * Lista TODAS as reclamações da empresa do usuário autenticado (uso exclusivo admin/equipe).
     * Retorna um DTO enriquecido com flags úteis para os filtros da tela administrativa.
     */
    @GetMapping("/admin")
    @Transactional
    public ResponseEntity<Object> listarTodasReclamacoes(Authentication authentication) {
        if (authentication == null
                || authentication instanceof AnonymousAuthenticationToken
                || !authentication.isAuthenticated()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        boolean ehEquipe = authentication.getAuthorities().stream()
                .anyMatch(a -> PERFIS_EQUIPE.contains(a.getAuthority()));
        if (!ehEquipe) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body("Acesso restrito à equipe interna.");
        }

        String[] partes = authentication.getName().split(":", -1);
        if (partes.length != 2) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        try {
            Integer idEmpresa = Integer.valueOf(partes[0]);

            List<ManifestacaoAdminDTO> lista = manifestacaoRepository
                    .findByIdEmpresaOrderByCriadoEmDesc(idEmpresa)
                    .stream()
                    .map(this::toAdminDTO)
                    .toList();

            return ResponseEntity.ok(lista);
        } catch (NumberFormatException e) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
    }

    private ManifestacaoAdminDTO toAdminDTO(Manifestacao m) {
        List<Proposta_solucao> propostas = solucaoRepository
                .findByManifestacao_IdManifestacao(m.getIdManifestacao());

        boolean temPropostaPendente = propostas.stream()
                .anyMatch(p -> "PENDENTE".equalsIgnoreCase(p.getStatusProposta())
                        || "AGUARDANDO_ACORDO".equalsIgnoreCase(p.getStatusProposta()));

        boolean temAnexo = !anexoRepository
                .findByIdManifestacao(m.getIdManifestacao()).isEmpty();

        boolean desejaAcordo = !Boolean.TRUE.equals(m.getAnonimo())
                && (m.desejaAcordoNosDados() || propostas.stream()
                .anyMatch(p -> Boolean.TRUE.equals(p.getDesejaAcordo())));

        return ManifestacaoAdminDTO.de(m, temPropostaPendente, temAnexo, desejaAcordo);
    }
}