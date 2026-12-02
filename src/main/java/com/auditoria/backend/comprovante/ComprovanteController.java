package com.auditoria.backend.comprovante;

import com.auditoria.backend.auth.Usuario;
import com.auditoria.backend.auth.UsuarioRepository;
import com.auditoria.backend.manifestacao.Manifestacao;
import com.auditoria.backend.manifestacao.ManifestacaoRepository;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

@RestController
@RequestMapping("/api/reclamacao/{idManifestacao}/comprovante")
public class ComprovanteController {

    private final ManifestacaoRepository manifestacaoRepository;
    private final UsuarioRepository usuarioRepository;
    private final ComprovanteService comprovanteService;

    public ComprovanteController(ManifestacaoRepository manifestacaoRepository,
                                 UsuarioRepository usuarioRepository,
                                 ComprovanteService comprovanteService) {
        this.manifestacaoRepository = manifestacaoRepository;
        this.usuarioRepository = usuarioRepository;
        this.comprovanteService = comprovanteService;
    }

    @GetMapping
    public ComprovanteService.Situacao situacao(@PathVariable Integer idManifestacao,
                                                Authentication authentication) {
        return comprovanteService.situacao(doSolicitante(idManifestacao, authentication));
    }

    @GetMapping("/original")
    public ResponseEntity<byte[]> baixarOriginal(@PathVariable Integer idManifestacao,
                                                 Authentication authentication) {
        Manifestacao manifestacao = doSolicitante(idManifestacao, authentication);
        byte[] pdf = comprovanteService.original(manifestacao);

        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("comprovante-reclamacao-" + manifestacao.getIdManifestacao() + ".pdf")
                        .build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(pdf);
    }

    @PostMapping(value = "/assinado", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<String> enviarAssinado(@PathVariable Integer idManifestacao,
                                                 @RequestParam(name = "arquivo", required = false) MultipartFile arquivo,
                                                 Authentication authentication) {
        comprovanteService.receberAssinado(doSolicitante(idManifestacao, authentication), arquivo);

        return texto(HttpStatus.CREATED,
                "Documento recebido. A assinatura ainda não foi validada.");
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<String> tratar(ResponseStatusException e) {
        return texto(e.getStatusCode(), e.getReason());
    }

    private static ResponseEntity<String> texto(org.springframework.http.HttpStatusCode status, String mensagem) {
        return ResponseEntity.status(status)
                .contentType(new MediaType("text", "plain", StandardCharsets.UTF_8))
                .body(mensagem);
    }

    /**
     * So o solicitante identificado acessa. Reclamacao de outra pessoa responde 404,
     * para nao revelar que ela existe.
     */
    private Manifestacao doSolicitante(Integer idManifestacao, Authentication authentication) {
        Usuario usuario = usuarioDaSessao(authentication);

        return manifestacaoRepository.findById(idManifestacao)
                .filter(m -> !Boolean.TRUE.equals(m.getAnonimo()))
                .filter(m -> Objects.equals(m.getIdSolicitante(), usuario.getIdUsuario()))
                .filter(m -> Objects.equals(m.getIdEmpresa(), usuario.getIdEmpresa()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Reclamação não encontrada."));
    }

    private Usuario usuarioDaSessao(Authentication authentication) {
        ResponseStatusException semSessao =
                new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Faça login novamente.");
        if (authentication == null || !authentication.isAuthenticated()) {
            throw semSessao;
        }
        // A sessão da ODRCON identifica o usuário como empresa:usuario.
        String[] partes = authentication.getName().split(":", -1);
        if (partes.length != 2) {
            throw semSessao;
        }
        try {
            Integer idEmpresa = Integer.valueOf(partes[0]);
            return usuarioRepository.findById(Integer.valueOf(partes[1]))
                    .filter(u -> idEmpresa.equals(u.getIdEmpresa()))
                    .filter(u -> Boolean.TRUE.equals(u.getAtivo()))
                    .orElseThrow(() -> semSessao);
        } catch (NumberFormatException e) {
            throw semSessao;
        }
    }
}
