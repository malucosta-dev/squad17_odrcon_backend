package com.auditoria.backend.avaliacao;

import com.auditoria.backend.auth.UsuarioRepository;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.MethodArgumentNotValidException;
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

        var usuario = usuarioRepository.findById(idUsuario)
            .filter(u -> Objects.equals(u.getIdEmpresa(), idEmpresa))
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

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> tratarValidacao(
            MethodArgumentNotValidException exception) {
        List<String> erros = exception.getBindingResult()
            .getFieldErrors()
            .stream()
            .map(erro -> erro.getDefaultMessage())
            .filter(Objects::nonNull)
            .toList();

        return ResponseEntity.badRequest()
            .body(Map.of("erros", erros.isEmpty() ? List.of("Respostas invalidas.") : erros));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> tratarCorpoInvalido() {
        return ResponseEntity.badRequest()
            .body(Map.of("erros", List.of("Corpo da requisicao invalido.")));
    }
}
