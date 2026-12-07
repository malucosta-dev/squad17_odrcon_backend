package com.auditoria.backend.termoacordo;

import jakarta.validation.Valid;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.Authentication;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/termos-acordo")
public class TermoAcordoController {

    private final TermoAcordoService termoAcordoService;

    public TermoAcordoController(TermoAcordoService termoAcordoService) {
        this.termoAcordoService = termoAcordoService;
    }

    @PostMapping
    public ResponseEntity<TermoAcordoResponse> criarRascunho(
            @Valid @RequestBody CriarTermoAcordoRequest request,
            Authentication authentication
    ) {
        TermoAcordoResponse criado = termoAcordoService.criarRascunho(request, authentication);
        return ResponseEntity.status(HttpStatus.CREATED).body(criado);
    }

    @PostMapping("/manifestacao/{idManifestacao}/gerar")
    public ResponseEntity<TermoAcordoResponse> gerarRascunhoAutomatico(
            @PathVariable Integer idManifestacao,
            @RequestParam(required = false) Integer idProposta,
            Authentication authentication
    ) {
        TermoAcordoResponse gerado = termoAcordoService.gerarRascunhoAutomatico(
                idManifestacao,
                idProposta,
                authentication
        );
        return ResponseEntity.status(HttpStatus.CREATED).body(gerado);
    }

    @GetMapping("/{idTermo}")
    public ResponseEntity<TermoAcordoResponse> consultarPorId(
            @PathVariable Integer idTermo,
            Authentication authentication
    ) {
        TermoAcordoResponse termo = termoAcordoService.consultarPorId(idTermo, authentication);
        return ResponseEntity.ok(termo);
    }

    @GetMapping("/manifestacao/{idManifestacao}")
    public ResponseEntity<List<TermoAcordoResponse>> listarPorManifestacao(
            @PathVariable Integer idManifestacao,
            @RequestParam(required = false) Integer idProposta,
            Authentication authentication
    ) {
        List<TermoAcordoResponse> termos = termoAcordoService.listarPorManifestacao(
                idManifestacao,
                idProposta,
                authentication
        );
        return ResponseEntity.ok(termos);
    }

    @GetMapping("/{idTermo}/pdf")
    public ResponseEntity<byte[]> baixarPdf(
            @PathVariable Integer idTermo,
            @RequestParam(defaultValue = "false") boolean inline,
            Authentication authentication
    ) {
        TermoAcordoService.PdfTermo pdf = termoAcordoService.gerarPdf(idTermo, authentication);
        ContentDisposition disposicao = (inline ? ContentDisposition.inline() : ContentDisposition.attachment())
                .filename(pdf.nomeArquivo(), StandardCharsets.UTF_8)
                .build();

        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, disposicao.toString())
                .body(pdf.bytes());
    }

    @PostMapping(value = "/{idTermo}/assinar", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<TermoAcordoResponse> enviarTermoAssinado(
            @PathVariable Integer idTermo,
            @RequestParam("arquivo") MultipartFile arquivo,
            Authentication authentication
    ) {
        TermoAcordoResponse atualizado = termoAcordoService.enviarTermoAssinado(
                idTermo,
                arquivo,
                authentication
        );
        return ResponseEntity.ok(atualizado);
    }

    @PutMapping("/{idTermo}")
    public ResponseEntity<TermoAcordoResponse> atualizarRascunho(
            @PathVariable Integer idTermo,
            @Valid @RequestBody AtualizarTermoAcordoRequest request,
            Authentication authentication
    ) {
        TermoAcordoResponse atualizado = termoAcordoService.atualizarRascunho(
                idTermo,
                request,
                authentication
        );
        return ResponseEntity.ok(atualizado);
    }

    @PatchMapping("/{idTermo}/emitir")
    public ResponseEntity<TermoAcordoResponse> emitir(
            @PathVariable Integer idTermo,
            Authentication authentication
    ) {
        TermoAcordoResponse emitido = termoAcordoService.emitir(idTermo, authentication);
        return ResponseEntity.ok(emitido);
    }

    @PatchMapping("/{idTermo}/cancelar")
    public ResponseEntity<TermoAcordoResponse> cancelar(
            @PathVariable Integer idTermo,
            Authentication authentication
    ) {
        TermoAcordoResponse cancelado = termoAcordoService.cancelar(idTermo, authentication);
        return ResponseEntity.ok(cancelado);
    }

    @DeleteMapping("/{idTermo}")
    public ResponseEntity<Void> excluirRascunho(
            @PathVariable Integer idTermo,
            Authentication authentication
    ) {
        termoAcordoService.excluirRascunho(idTermo, authentication);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{idTermo}/versoes")
    public ResponseEntity<TermoAcordoResponse> criarNovaVersao(
            @PathVariable Integer idTermo,
            @Valid @RequestBody(required = false) CriarVersaoTermoAcordoRequest request,
            Authentication authentication
    ) {
        TermoAcordoResponse novaVersao = termoAcordoService.criarNovaVersao(
                idTermo,
                request,
                authentication
        );
        return ResponseEntity.status(HttpStatus.CREATED).body(novaVersao);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, String>> tratarValidacao(
            MethodArgumentNotValidException exception
    ) {
        FieldError fieldError = exception.getBindingResult().getFieldError();
        String mensagem = (fieldError != null && fieldError.getDefaultMessage() != null)
                ? fieldError.getDefaultMessage()
                : "Dados de entrada inválidos.";

        return ResponseEntity
                .status(HttpStatus.BAD_REQUEST)
                .body(Map.of("erro", mensagem));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    public ResponseEntity<Map<String, String>> tratarRequisicaoMalFormada() {
        return ResponseEntity
                .status(HttpStatus.BAD_REQUEST)
                .body(Map.of("erro", "Formato de requisição inválido."));
    }

    @ExceptionHandler(TermoAcordoException.class)
    public ResponseEntity<Map<String, String>> tratarErroDominio(
            TermoAcordoException exception
    ) {
        return ResponseEntity
                .status(exception.getStatus())
                .body(Map.of("erro", exception.getMessage()));
    }
}
