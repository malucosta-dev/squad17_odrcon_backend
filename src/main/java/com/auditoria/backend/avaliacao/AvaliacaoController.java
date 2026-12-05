package com.auditoria.backend.avaliacao;

import com.auditoria.backend.auth.UsuarioRepository;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.Objects;

@RestController
@RequestMapping("/api/who5/avaliacoes")
public class AvaliacaoController {

    private final AvaliacaoRepository repository;
    private final UsuarioRepository usuarioRepository;

    public AvaliacaoController(
            AvaliacaoRepository repository,
            UsuarioRepository usuarioRepository) {
        this.repository = repository;
        this.usuarioRepository = usuarioRepository;
    }

    @PostMapping
    public ResponseEntity<?> enviar(
            @Valid @RequestBody AvaliacaoDTO dto,
            Authentication auth) {

        if (auth == null || !auth.isAuthenticated()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(Map.of("erros", List.of("Faca login.")));
        }

        String[] partes = auth.getName().split(":", -1);

        if (partes.length != 2) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        Integer idEmpresa;
        Integer idUsuario;

        try {
            idEmpresa = Integer.valueOf(partes[0]);
            idUsuario = Integer.valueOf(partes[1]);
        } catch (NumberFormatException e) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        var usuario = usuarioRepository
            .findByEmailUsuarioIgnoreCaseAndIdEmpresa(
                dto.identificacao().email().trim(), idEmpresa)
            .filter(u -> Objects.equals(u.getIdUsuario(), idUsuario))
            .filter(u -> Boolean.TRUE.equals(u.getAtivo()));

        if (usuario.isEmpty()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(Map.of("erros", List.of("Identificacao invalida.")));
        }

        repository.save(
            new Who5Avaliacao(idEmpresa, dto.avaliacao().respostas())
        );

        return ResponseEntity.status(HttpStatus.CREATED)
            .body(Map.of("mensagem", "Avaliacao registrada com sucesso."));
    }
}
