package com.auditoria.backend.anexo;

import com.auditoria.backend.auth.Usuario;
import com.auditoria.backend.auth.UsuarioRepository;
import com.auditoria.backend.manifestacao.Manifestacao;
import com.auditoria.backend.manifestacao.ManifestacaoRepository;
import com.auditoria.backend.solucao.SolucaoController;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

@RestController
@RequestMapping("/api/anexos")
@CrossOrigin(origins = "http://localhost:5173")
public class AnexoController {

    private final AnexoRepository anexoRepository;
    private final AnexoService anexoService;
    private final ManifestacaoRepository manifestacaoRepository;
    private final UsuarioRepository usuarioRepository;

    public AnexoController(
            AnexoRepository anexoRepository,
            AnexoService anexoService,
            ManifestacaoRepository manifestacaoRepository,
            UsuarioRepository usuarioRepository
    ) {
        this.anexoRepository = anexoRepository;
        this.anexoService = anexoService;
        this.manifestacaoRepository = manifestacaoRepository;
        this.usuarioRepository = usuarioRepository;
    }

    public record AnexoResumoDTO(
            Integer idAnexo,
            String tipoAnexo,
            String nomeArquivo,
            String extensao,
            LocalDateTime criadoEmAnexo
    ) {}

    @GetMapping("/manifestacao/{idManifestacao}")
    public ResponseEntity<List<AnexoResumoDTO>> listarPorManifestacao(
            @PathVariable Integer idManifestacao,
            Authentication authentication
    ) {
        Optional<Usuario> usuarioOpt = usuarioDaSessao(authentication);
        if (usuarioOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        Usuario usuario = usuarioOpt.get();
        Optional<Manifestacao> manifestacaoOpt = manifestacaoRepository.findById(idManifestacao)
                .filter(m -> Objects.equals(usuario.getIdEmpresa(), m.getIdEmpresa()));

        if (manifestacaoOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }

        Manifestacao manifestacao = manifestacaoOpt.get();
        if (!podeAcessar(usuario, manifestacao, authentication)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }

        List<AnexoResumoDTO> anexos = anexoRepository.findByIdManifestacao(idManifestacao)
                .stream()
                .map(anexo -> new AnexoResumoDTO(
                        anexo.getIdAnexo(),
                        anexo.getTipoAnexo(),
                        anexoService.nomeExibicao(anexo),
                        anexoService.extrairExtensao(anexo),
                        anexo.getCriadoEmAnexo()
                ))
                .toList();

        return ResponseEntity.ok(anexos);
    }

    @GetMapping("/{idAnexo}/arquivo")
    public ResponseEntity<Resource> baixarOuVisualizar(
            @PathVariable Integer idAnexo,
            @RequestParam(defaultValue = "false") boolean download,
            Authentication authentication
    ) {
        Optional<Usuario> usuarioOpt = usuarioDaSessao(authentication);
        if (usuarioOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        Optional<Anexo> anexoOpt = anexoRepository.findById(idAnexo);
        if (anexoOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }

        Anexo anexo = anexoOpt.get();
        Usuario usuario = usuarioOpt.get();
        Optional<Manifestacao> manifestacaoOpt = manifestacaoRepository.findById(anexo.getIdManifestacao())
                .filter(m -> Objects.equals(usuario.getIdEmpresa(), m.getIdEmpresa()));

        if (manifestacaoOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }

        if (!podeAcessar(usuario, manifestacaoOpt.get(), authentication)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }

        Path caminho = anexoService.carregarArquivo(anexo);
        Resource recurso = new FileSystemResource(caminho);
        String nomeArquivo = anexoService.nomeExibicao(anexo);
        MediaType mediaType = MediaType.parseMediaType(anexoService.detectarMimeType(anexo));

        ContentDisposition disposicao = (download ? ContentDisposition.attachment() : ContentDisposition.inline())
                .filename(nomeArquivo, StandardCharsets.UTF_8)
                .build();

        return ResponseEntity.ok()
                .contentType(mediaType)
                .header(HttpHeaders.CONTENT_DISPOSITION, disposicao.toString())
                .body(recurso);
    }

    private Optional<Usuario> usuarioDaSessao(Authentication authentication) {
        if (authentication == null
                || authentication instanceof AnonymousAuthenticationToken
                || !authentication.isAuthenticated()) {
            return Optional.empty();
        }

        String[] identificacao = authentication.getName().split(":", -1);
        if (identificacao.length != 2) {
            return Optional.empty();
        }

        try {
            Integer idEmpresa = Integer.valueOf(identificacao[0]);
            Integer idUsuario = Integer.valueOf(identificacao[1]);

            return usuarioRepository.findById(idUsuario)
                    .filter(u -> idEmpresa.equals(u.getIdEmpresa()))
                    .filter(u -> Boolean.TRUE.equals(u.getAtivo()));
        } catch (NumberFormatException exception) {
            return Optional.empty();
        }
    }

    private boolean podeAcessar(Usuario usuario, Manifestacao manifestacao, Authentication authentication) {
        boolean ehSolicitante = Objects.equals(usuario.getIdUsuario(), manifestacao.getIdSolicitante());
        boolean ehEquipe = authentication.getAuthorities().stream()
                .anyMatch(a -> SolucaoController.PERFIS_EQUIPE.contains(a.getAuthority()));
        return ehSolicitante || ehEquipe;
    }
}
