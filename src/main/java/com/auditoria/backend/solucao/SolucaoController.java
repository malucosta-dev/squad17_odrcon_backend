package com.auditoria.backend.solucao;

import com.auditoria.backend.auth.Usuario;
import com.auditoria.backend.auth.UsuarioRepository;
import com.auditoria.backend.manifestacao.Manifestacao;
import com.auditoria.backend.manifestacao.ManifestacaoRepository;
import com.auditoria.backend.manifestacao.ManifestacaoStatusService;
import com.auditoria.backend.solucao.solucaoDTO.CriarSolucaoDTO;
import com.auditoria.backend.termoacordo.TermoAcordoException;
import jakarta.transaction.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

@RestController
@RequestMapping("/api/solucoes")
@CrossOrigin(origins = "http://localhost:5173")
public class SolucaoController {

    public static final Set<String> PERFIS_EQUIPE = Set.of(
            "ROLE_ADMIN",
            "ROLE_RESPONSAVEL",
            "ROLE_COLABORADOR"
    );

    private static final Set<String> PERFIS_EQUIPE_BANCO = Set.of(
            "ADMIN",
            "RESPONSAVEL",
            "COLABORADOR"
    );

    private final Proposta_solucaoRepository solucaoRepository;
    private final ManifestacaoRepository manifestacaoRepository;
    private final UsuarioRepository usuarioRepository;
    private final ManifestacaoStatusService manifestacaoStatusService;

    public SolucaoController(
            Proposta_solucaoRepository solucaoRepository,
            ManifestacaoRepository manifestacaoRepository,
            UsuarioRepository usuarioRepository,
            ManifestacaoStatusService manifestacaoStatusService
    ) {
        this.solucaoRepository = solucaoRepository;
        this.manifestacaoRepository = manifestacaoRepository;
        this.usuarioRepository = usuarioRepository;
        this.manifestacaoStatusService = manifestacaoStatusService;
    }

    public record PropostaResumo(
            Integer idProposta,
            String descricaoProposta,
            Boolean desejaAcordo,
            String statusProposta,
            String autorExibicao,
            String origemProposta
    ) {}

    @PostMapping("/reclamacao/{idManifestacao}")
    @Transactional
    public ResponseEntity<String> criarProposta(
            @PathVariable Integer idManifestacao,
            @RequestBody CriarSolucaoDTO dto,
            Authentication authentication
    ) {
        if (dto.descricaoProposta() == null || dto.descricaoProposta().isBlank()) {
            return ResponseEntity.badRequest()
                    .body("A descrição da proposta é obrigatória.");
        }

        Optional<Usuario> autorOpt = usuarioDaSessao(authentication);
        if (autorOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body("Faça login para enviar uma proposta.");
        }

        Usuario autor = autorOpt.get();
        Optional<Manifestacao> manifestacaoOpt =
                buscarManifestacaoDaEmpresa(idManifestacao, autor);

        if (manifestacaoOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body("Reclamação não encontrada.");
        }

        Manifestacao manifestacao = manifestacaoOpt.get();
        boolean solicitante = ehSolicitante(autor, manifestacao);

        if (!solicitante && !ehEquipe(authentication)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body("Você não pode propor uma solução para esta reclamação.");
        }

        if ("RESOLVIDA".equalsIgnoreCase(manifestacao.getStatus())
                || "AGUARDANDO_ASSINATURA".equalsIgnoreCase(manifestacao.getStatus())) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body("Não é possível propor soluções para uma reclamação já resolvida.");
        }

        Proposta_solucao proposta = new Proposta_solucao(
                null,
                manifestacao,
                dto.descricaoProposta(),
                Boolean.TRUE.equals(dto.desejaAcordo()),
                "PENDENTE",
                null,
                null
        );

        proposta.registrarAutoria(
                autor.getIdUsuario(),
                solicitante ? "SOLICITANTE" : "EQUIPE"
        );

        boolean manifestacaoComAcordo = manifestacaoDesejaAcordo(manifestacao)
                || Boolean.TRUE.equals(dto.desejaAcordo());

        // Se a equipe responde em reclamação sem acordo, conclui e resolve diretamente
        if (!solicitante && !manifestacaoComAcordo) {
            proposta.setStatusProposta("CONCLUIDA");
            solucaoRepository.save(proposta);

            manifestacaoStatusService.atualizarStatus(manifestacao, "RESOLVIDA");

            return ResponseEntity.status(HttpStatus.CREATED)
                    .body("Solução registrada e reclamação marcada como resolvida.");
        }

        solucaoRepository.save(proposta);

        // Proposta criada → manifestação entra em negociação
        if (!"EM_ACORDO".equalsIgnoreCase(manifestacao.getStatus())) {
            manifestacaoStatusService.atualizarStatus(manifestacao, "EM_ACORDO");
        }

        return ResponseEntity.status(HttpStatus.CREATED)
                .body("Proposta de solução criada com sucesso.");
    }

    @PostMapping("/reclamacao/{idManifestacao}/resolver")
    @Transactional
    public ResponseEntity<String> resolverDiretamente(
            @PathVariable Integer idManifestacao,
            @RequestBody(required = false) CriarSolucaoDTO dto,
            Authentication authentication
    ) {
        Optional<Usuario> autorOpt = usuarioDaSessao(authentication);
        if (autorOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body("Faça login para resolver a reclamação.");
        }

        Usuario autor = autorOpt.get();
        Optional<Manifestacao> manifestacaoOpt =
                buscarManifestacaoDaEmpresa(idManifestacao, autor);

        if (manifestacaoOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body("Reclamação não encontrada.");
        }

        if (!ehEquipe(authentication)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body("Apenas membros da equipe podem resolver esta reclamação.");
        }

        Manifestacao manifestacao = manifestacaoOpt.get();
        if ("RESOLVIDA".equalsIgnoreCase(manifestacao.getStatus())
                || "AGUARDANDO_ASSINATURA".equalsIgnoreCase(manifestacao.getStatus())) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body("Esta reclamação já foi finalizada ou aguarda assinatura.");
        }

        if (dto != null && dto.descricaoProposta() != null && !dto.descricaoProposta().isBlank()) {
            Proposta_solucao registro = new Proposta_solucao(
                    null,
                    manifestacao,
                    dto.descricaoProposta().trim(),
                    false,
                    "CONCLUIDA",
                    null,
                    null
            );
            registro.registrarAutoria(autor.getIdUsuario(), "EQUIPE");
            solucaoRepository.save(registro);
        }

        manifestacaoStatusService.atualizarStatus(manifestacao, "RESOLVIDA");

        return ResponseEntity.ok("Reclamação marcada como resolvida com sucesso.");
    }

    @GetMapping("/reclamacao/{idManifestacao}")
    @Transactional
    public ResponseEntity<List<PropostaResumo>> listarPropostas(
            @PathVariable Integer idManifestacao,
            Authentication authentication
    ) {
        Optional<Usuario> usuarioOpt = usuarioDaSessao(authentication);
        if (usuarioOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        Usuario usuario = usuarioOpt.get();
        Optional<Manifestacao> manifestacaoOpt =
                buscarManifestacaoDaEmpresa(idManifestacao, usuario);

        if (manifestacaoOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }

        Manifestacao manifestacao = manifestacaoOpt.get();
        if (!ehSolicitante(usuario, manifestacao) && !ehEquipe(authentication)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }

        List<PropostaResumo> propostas = solucaoRepository
                .findByManifestacao_IdManifestacao(idManifestacao)
                .stream()
                .map(proposta -> new PropostaResumo(
                        proposta.getIdProposta(),
                        proposta.getDescricaoProposta(),
                        proposta.getDesejaAcordo(),
                        proposta.getStatusProposta(),
                        autorExibicao(proposta, manifestacao),
                        proposta.getOrigemProposta()
                ))
                .toList();

        return ResponseEntity.ok(propostas);
    }

    @PatchMapping("/{idProposta}/recusar")
    @Transactional
    public ResponseEntity<String> recusarProposta(@PathVariable Integer idProposta) {
        Optional<Proposta_solucao> propostaOpt = solucaoRepository.findById(idProposta);
        if (propostaOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body("Proposta de solução não encontrada.");
        }

        Proposta_solucao proposta = propostaOpt.get();
        if (propostaFinalizada(proposta)) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body("Esta proposta já foi finalizada com status: "
                            + proposta.getStatusProposta());
        }

        proposta.setStatusProposta("RECUSADA");
        solucaoRepository.save(proposta);

        // Mantém a manifestação em negociação enquanto houver outras propostas abertas ou recusadas
        Manifestacao manifestacaoRecusada = proposta.getManifestacao();
        String statusAtual = manifestacaoRecusada.getStatus();
        boolean jaFinalizada = "RESOLVIDA".equalsIgnoreCase(statusAtual)
                || "AGUARDANDO_ASSINATURA".equalsIgnoreCase(statusAtual);
        if (!jaFinalizada) {
            manifestacaoStatusService.atualizarStatus(manifestacaoRecusada, "EM_ACORDO");
        }

        return ResponseEntity.ok("Proposta recusada com sucesso.");
    }

    @PatchMapping("/{idProposta}/aceitar")
    @Transactional
    public ResponseEntity<String> aceitarProposta(
            @PathVariable Integer idProposta,
            Authentication authentication
    ) {
        Optional<Usuario> usuarioOpt = usuarioDaSessao(authentication);
        if (usuarioOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body("Faça login para aceitar uma proposta.");
        }

        Usuario usuario = usuarioOpt.get();
        Optional<Proposta_solucao> propostaOpt = solucaoRepository.findById(idProposta);
        if (propostaOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body("Proposta de solução não encontrada.");
        }

        Proposta_solucao proposta = propostaOpt.get();
        Manifestacao manifestacao = proposta.getManifestacao();
        if (manifestacao == null
                || !Objects.equals(usuario.getIdEmpresa(), manifestacao.getIdEmpresa())) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body("Proposta de solução não encontrada.");
        }

        boolean solicitante = ehSolicitante(usuario, manifestacao);
        if (!solicitante && !ehEquipeAutorizada(authentication, usuario)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body("Você não tem permissão para aceitar esta proposta.");
        }

        if (propostaFinalizada(proposta)) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body("Esta proposta já foi finalizada com status: "
                            + proposta.getStatusProposta());
        }

        proposta.setStatusProposta("ACEITA");
        solucaoRepository.save(proposta);

        for (Proposta_solucao outra : solucaoRepository
                .findByManifestacao_IdManifestacao(manifestacao.getIdManifestacao())) {
            boolean outraProposta = !outra.getIdProposta().equals(proposta.getIdProposta());
            boolean emAberto = "PENDENTE".equalsIgnoreCase(outra.getStatusProposta())
                    || "AGUARDANDO_ACORDO".equalsIgnoreCase(outra.getStatusProposta());

            if (outraProposta && emAberto) {
                outra.setStatusProposta("RECUSADA");
                solucaoRepository.save(outra);
            }
        }

        // Se a manifestação ou a proposta deseja acordo → entra em AGUARDANDO_ASSINATURA
        // pelo serviço centralizado, que garante a emissão automática do Termo de Acordo na mesma transação.
        // Caso contrário → reclamação resolvida diretamente, sem gerar termo.
        boolean desejaAcordo = manifestacaoDesejaAcordo(manifestacao)
                || Boolean.TRUE.equals(proposta.getDesejaAcordo());
        if (desejaAcordo) {
            manifestacaoStatusService.atualizarStatus(
                    manifestacao,
                    ManifestacaoStatusService.STATUS_AGUARDANDO_ASSINATURA,
                    proposta
            );
        } else {
            manifestacaoStatusService.atualizarStatus(manifestacao, "RESOLVIDA");
        }

        return ResponseEntity.ok("Proposta aceita com sucesso.");
    }

    @ExceptionHandler(TermoAcordoException.class)
    public ResponseEntity<String> tratarErroGeracaoTermo(TermoAcordoException exception) {
        return ResponseEntity.status(exception.getStatus()).body(exception.getMessage());
    }

    private Optional<Usuario> usuarioDaSessao(Authentication authentication) {
        if (authentication == null
                || authentication instanceof AnonymousAuthenticationToken
                || !authentication.isAuthenticated()) {
            return Optional.empty();
        }

        String principal = authentication.getName();
        if (principal == null || principal.isBlank()) {
            return Optional.empty();
        }

        // A sessão da ODRCON identifica o usuário como empresa:usuario.
        String[] identificacao = principal.split(":", -1);
        if (identificacao.length != 2) {
            return Optional.empty();
        }

        Integer idEmpresa;
        Integer idUsuario;
        try {
            idEmpresa = Integer.valueOf(identificacao[0]);
            idUsuario = Integer.valueOf(identificacao[1]);
        } catch (NumberFormatException exception) {
            return Optional.empty();
        }

        return usuarioRepository.findById(idUsuario)
                .filter(usuario -> idEmpresa.equals(usuario.getIdEmpresa()))
                .filter(usuario -> Boolean.TRUE.equals(usuario.getAtivo()));
    }

    private Optional<Manifestacao> buscarManifestacaoDaEmpresa(
            Integer idManifestacao,
            Usuario usuario
    ) {
        return manifestacaoRepository.findById(idManifestacao)
                .filter(manifestacao -> usuario.getIdEmpresa().equals(manifestacao.getIdEmpresa()));
    }

    private boolean ehSolicitante(Usuario usuario, Manifestacao manifestacao) {
        return usuario.getIdUsuario() != null
                && Objects.equals(usuario.getIdUsuario(), manifestacao.getIdSolicitante());
    }

    private boolean ehEquipe(Authentication authentication) {
        return authentication.getAuthorities() != null
                && authentication.getAuthorities().stream()
                .anyMatch(permissao -> PERFIS_EQUIPE.contains(permissao.getAuthority()));
    }

    private boolean ehEquipeAutorizada(Authentication authentication, Usuario usuario) {
        return ehEquipe(authentication)
                && usuario.getPerfilUsuario() != null
                && PERFIS_EQUIPE_BANCO.contains(usuario.getPerfilUsuario());
    }

    private String autorExibicao(Proposta_solucao proposta, Manifestacao manifestacao) {
        boolean origemSolicitante = "SOLICITANTE".equals(proposta.getOrigemProposta());
        String rotuloPadrao = origemSolicitante
                ? "Proposta do solicitante"
                : "Autor não registrado";

        if (proposta.getIdAutor() == null
                || (origemSolicitante && manifestacao.getIdSolicitante() == null)) {
            return rotuloPadrao;
        }

        return usuarioRepository.findById(proposta.getIdAutor())
                .filter(usuario -> Objects.equals(usuario.getIdEmpresa(), manifestacao.getIdEmpresa()))
                .map(Usuario::getNomeUsuario)
                .filter(nome -> !nome.isBlank())
                .map(nome -> "Proposta de " + nome)
                .orElse(rotuloPadrao);
    }

    private boolean manifestacaoDesejaAcordo(Manifestacao manifestacao) {
        if (manifestacao.desejaAcordoNosDados()) {
            return true;
        }
        return solucaoRepository.findByManifestacao_IdManifestacao(manifestacao.getIdManifestacao()).stream()
                .anyMatch(p -> Boolean.TRUE.equals(p.getDesejaAcordo()));
    }

    private boolean propostaFinalizada(Proposta_solucao proposta) {
        return "ACEITA".equalsIgnoreCase(proposta.getStatusProposta())
                || "RECUSADA".equalsIgnoreCase(proposta.getStatusProposta())
                || "CONCLUIDA".equalsIgnoreCase(proposta.getStatusProposta());
    }
}