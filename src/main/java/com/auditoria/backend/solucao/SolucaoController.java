package com.auditoria.backend.solucao;

import com.auditoria.backend.auth.Usuario;
import com.auditoria.backend.auth.UsuarioRepository;
import com.auditoria.backend.manifestacao.Manifestacao;
import com.auditoria.backend.manifestacao.ManifestacaoRepository;
import com.auditoria.backend.solucao.solucaoDTO.CriarSolucaoDTO;
import com.auditoria.backend.termoacordo.TermoAcordoException;
import com.auditoria.backend.termoacordo.TermoAcordoService;
import jakarta.transaction.Transactional;
import org.springframework.beans.factory.annotation.Autowired;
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

    private final Proposta_solucaoRepository solucaoRepository;
    private final ManifestacaoRepository manifestacaoRepository;
    private final UsuarioRepository usuarioRepository;
    private final TermoAcordoService termoAcordoService;

    public SolucaoController(
            Proposta_solucaoRepository solucaoRepository,
            ManifestacaoRepository manifestacaoRepository,
            UsuarioRepository usuarioRepository
    ) {
        this(solucaoRepository, manifestacaoRepository, usuarioRepository, null);
    }

    @Autowired
    public SolucaoController(
            Proposta_solucaoRepository solucaoRepository,
            ManifestacaoRepository manifestacaoRepository,
            UsuarioRepository usuarioRepository,
            TermoAcordoService termoAcordoService
    ) {
        this.solucaoRepository = solucaoRepository;
        this.manifestacaoRepository = manifestacaoRepository;
        this.usuarioRepository = usuarioRepository;
        this.termoAcordoService = termoAcordoService;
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

        boolean anonima = Boolean.TRUE.equals(manifestacao.getAnonimo());
        boolean acordoNaProposta = !anonima && Boolean.TRUE.equals(dto.desejaAcordo());

        Proposta_solucao proposta = new Proposta_solucao(
                null,
                manifestacao,
                dto.descricaoProposta(),
                acordoNaProposta,
                "PENDENTE",
                null,
                null
        );

        proposta.registrarAutoria(
                autor.getIdUsuario(),
                solicitante ? "SOLICITANTE" : "EQUIPE"
        );

        boolean manifestacaoComAcordo = !anonima
                && (manifestacaoDesejaAcordo(manifestacao) || acordoNaProposta);

        // Se a equipe responde em reclamação sem acordo, conclui e resolve diretamente
        if (!solicitante && !manifestacaoComAcordo) {
            proposta.setStatusProposta("CONCLUIDA");
            solucaoRepository.save(proposta);

            manifestacao.setStatus("RESOLVIDA");
            manifestacaoRepository.save(manifestacao);

            return ResponseEntity.status(HttpStatus.CREATED)
                    .body("Solução registrada e reclamação marcada como resolvida.");
        }

        solucaoRepository.save(proposta);

        // Proposta criada → manifestação entra em negociação
        if (!"EM_ACORDO".equalsIgnoreCase(manifestacao.getStatus())) {
            manifestacao.setStatus("EM_ACORDO");
            manifestacaoRepository.save(manifestacao);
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

        manifestacao.setStatus("RESOLVIDA");
        manifestacaoRepository.save(manifestacao);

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
    public ResponseEntity<String> recusarProposta(
            @PathVariable Integer idProposta,
            Authentication authentication
    ) {
        Optional<Usuario> usuarioOpt = usuarioDaSessao(authentication);
        if (usuarioOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body("Faça login para recusar uma proposta.");
        }

        Optional<Proposta_solucao> propostaOpt = solucaoRepository.findById(idProposta);
        if (propostaOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body("Proposta de solução não encontrada.");
        }

        Proposta_solucao proposta = propostaOpt.get();
        Manifestacao manifestacaoRecusada = proposta.getManifestacao();
        Usuario usuario = usuarioOpt.get();

        if (manifestacaoRecusada == null
                || !Objects.equals(usuario.getIdEmpresa(), manifestacaoRecusada.getIdEmpresa())) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body("Proposta de solução não encontrada.");
        }

        if (!ehSolicitante(usuario, manifestacaoRecusada) && !ehEquipe(authentication)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body("Você não tem permissão para recusar esta proposta.");
        }

        if (propostaFinalizada(proposta)) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body("Esta proposta já foi finalizada com status: "
                            + proposta.getStatusProposta());
        }

        proposta.setStatusProposta("RECUSADA");
        solucaoRepository.save(proposta);

        // Mantém a manifestação em negociação enquanto houver outras propostas abertas ou recusadas
        String statusAtual = manifestacaoRecusada.getStatus();
        boolean jaFinalizada = "RESOLVIDA".equalsIgnoreCase(statusAtual)
                || "AGUARDANDO_ASSINATURA".equalsIgnoreCase(statusAtual);
        if (!jaFinalizada) {
            manifestacaoRecusada.setStatus("EM_ACORDO");
            manifestacaoRepository.save(manifestacaoRecusada);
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

        Optional<Proposta_solucao> propostaOpt = solucaoRepository.findById(idProposta);
        if (propostaOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body("Proposta de solução não encontrada.");
        }

        Proposta_solucao proposta = propostaOpt.get();
        Manifestacao manifestacao = proposta.getManifestacao();
        Usuario usuario = usuarioOpt.get();

        if (manifestacao == null
                || !Objects.equals(usuario.getIdEmpresa(), manifestacao.getIdEmpresa())) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body("Proposta de solução não encontrada.");
        }

        if (!ehSolicitante(usuario, manifestacao) && !ehEquipe(authentication)) {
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

        // Reclamações anônimas nunca entram em acordo formal nem geram termo.
        // Caso contrário, se desejar acordo → aguarda assinatura e emite o termo na mesma transação.
        boolean anonima = Boolean.TRUE.equals(manifestacao.getAnonimo());
        boolean desejaAcordo = !anonima
                && (manifestacaoDesejaAcordo(manifestacao) || Boolean.TRUE.equals(proposta.getDesejaAcordo()));
        manifestacao.setStatus(desejaAcordo ? "AGUARDANDO_ASSINATURA" : "RESOLVIDA");
        manifestacaoRepository.save(manifestacao);

        if (desejaAcordo && termoAcordoService != null) {
            termoAcordoService.garantirTermoEmitidoParaManifestacao(manifestacao, proposta);
        }

        return ResponseEntity.ok("Proposta aceita com sucesso.");
    }

    @ExceptionHandler(TermoAcordoException.class)
    public ResponseEntity<String> tratarErroTermoAcordo(TermoAcordoException exception) {
        return ResponseEntity
                .status(exception.getStatus())
                .body(exception.getMessage());
    }

    private Optional<Usuario> usuarioDaSessao(Authentication authentication) {
        if (authentication == null
                || authentication instanceof AnonymousAuthenticationToken
                || !authentication.isAuthenticated()) {
            return Optional.empty();
        }

        // A sessão da ODRCON identifica o usuário como empresa:usuario.
        String[] identificacao = authentication.getName().split(":", -1);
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
        return Objects.equals(usuario.getIdUsuario(), manifestacao.getIdSolicitante());
    }

    private boolean ehEquipe(Authentication authentication) {
        return authentication.getAuthorities().stream()
                .anyMatch(permissao -> PERFIS_EQUIPE.contains(permissao.getAuthority()));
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
        if (Boolean.TRUE.equals(manifestacao.getAnonimo())) {
            return false;
        }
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