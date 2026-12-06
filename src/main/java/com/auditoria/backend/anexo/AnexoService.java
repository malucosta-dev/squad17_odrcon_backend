package com.auditoria.backend.anexo;

import com.auditoria.backend.manifestacao.Manifestacao;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Valida, guarda o arquivo na pasta de uploads e anota o anexo no banco.
 * Isolado aqui para trocar a pasta local por um bucket no futuro sem mexer no resto.
 */
@Service
public class AnexoService {

    // extensao permitida -> tipo gravado em anexo.tipo_anexo
    private static final Map<String, String> TIPOS_PERMITIDOS = Map.ofEntries(
            Map.entry("pdf", "DOCUMENTO"),
            Map.entry("doc", "DOCUMENTO"),
            Map.entry("docx", "DOCUMENTO"),
            Map.entry("txt", "DOCUMENTO"),
            Map.entry("png", "IMAGEM"),
            Map.entry("jpg", "IMAGEM"),
            Map.entry("jpeg", "IMAGEM"),
            Map.entry("webp", "IMAGEM"),
            Map.entry("mp3", "AUDIO"),
            Map.entry("wav", "AUDIO"),
            Map.entry("mp4", "VIDEO")
    );

    private final AnexoRepository anexoRepository;
    private final Path pastaUploads;
    private final long tamanhoMaximoBytes;

    public AnexoService(AnexoRepository anexoRepository,
                        @Value("${odrcon.uploads.dir:uploads}") String pastaUploads,
                        @Value("${odrcon.uploads.max-bytes:10485760}") long tamanhoMaximoBytes) {
        this.anexoRepository = anexoRepository;
        this.pastaUploads = Path.of(pastaUploads).toAbsolutePath().normalize();
        this.tamanhoMaximoBytes = tamanhoMaximoBytes;
    }

    /** Nao ha arquivo para guardar (campo opcional do formulario). */
    public static boolean semArquivo(MultipartFile arquivo) {
        return arquivo == null || arquivo.isEmpty();
    }

    /**
     * Confere o arquivo SEM gravar nada. Chamar antes de registrar a reclamacao,
     * para um arquivo invalido nao "queimar" o texto no detector de duplicidade.
     */
    public void validar(MultipartFile arquivo) {
        if (semArquivo(arquivo)) {
            return;
        }
        if (arquivo.getSize() > tamanhoMaximoBytes) {
            throw new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE,
                    "Arquivo maior que o limite de " + (tamanhoMaximoBytes / (1024 * 1024)) + " MB.");
        }
        extensaoPermitida(arquivo);
    }

    /** Guarda o arquivo e cria a linha em anexo. Devolve null se nao veio arquivo. */
    public Anexo salvar(Manifestacao manifestacao, MultipartFile arquivo) {
        if (semArquivo(arquivo)) {
            return null;
        }
        validar(arquivo);

        String extensao = extensaoPermitida(arquivo);
        // Nome novo e aleatorio: o nome enviado pelo usuario nunca vira caminho em disco.
        String caminhoRelativo = "manifestacao-" + manifestacao.getIdManifestacao()
                + "/" + UUID.randomUUID() + "." + extensao;
        Path destino = pastaUploads.resolve(caminhoRelativo).normalize();
        if (!destino.startsWith(pastaUploads)) {
            throw new IllegalStateException("Caminho de upload invalido.");
        }

        try {
            Files.createDirectories(destino.getParent());
            try (InputStream entrada = arquivo.getInputStream()) {
                Files.copy(entrada, destino, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Nao foi possivel guardar o anexo.", e);
        }

        // Se algo falhar depois (banco ou rollback da reclamacao), nao deixa arquivo orfao.
        apagarSeNaoConfirmar(destino);

        try {
            return anexoRepository.save(new Anexo(
                    manifestacao.getIdManifestacao(),
                    TIPOS_PERMITIDOS.get(extensao),
                    caminhoRelativo));
        } catch (RuntimeException e) {
            apagarQuieto(destino);
            throw e;
        }
    }

    private String extensaoPermitida(MultipartFile arquivo) {
        String nome = arquivo.getOriginalFilename();
        int ponto = nome == null ? -1 : nome.lastIndexOf('.');
        String extensao = ponto < 0 ? "" : nome.substring(ponto + 1).toLowerCase(Locale.ROOT);
        if (!TIPOS_PERMITIDOS.containsKey(extensao)) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                    "Tipo de arquivo nao permitido. Aceitos: " + String.join(", ", TIPOS_PERMITIDOS.keySet()) + ".");
        }
        return extensao;
    }

    private void apagarSeNaoConfirmar(Path arquivo) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_COMMITTED) {
                    apagarQuieto(arquivo);
                }
            }
        });
    }

    /** Resolve e valida o caminho do arquivo salvo em disco para leitura/download. */
    public Path carregarArquivo(Anexo anexo) {
        if (anexo == null || anexo.getUrlArquivoAnexo() == null || anexo.getUrlArquivoAnexo().isBlank()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Arquivo anexo não encontrado.");
        }
        Path destino = pastaUploads.resolve(anexo.getUrlArquivoAnexo()).normalize();
        if (!destino.startsWith(pastaUploads) || !Files.exists(destino) || !Files.isRegularFile(destino)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Arquivo anexo não encontrado.");
        }
        return destino;
    }

    /** Extrai a extensão em minúsculas ou string vazia se ausente. */
    public String extrairExtensao(Anexo anexo) {
        String url = anexo == null ? null : anexo.getUrlArquivoAnexo();
        int ponto = url == null ? -1 : url.lastIndexOf('.');
        return ponto < 0 ? "" : url.substring(ponto + 1).toLowerCase(Locale.ROOT);
    }

    /** Retorna o nome amigável do arquivo para exibição e download. */
    public String nomeExibicao(Anexo anexo) {
        String ext = extrairExtensao(anexo);
        return ext.isBlank() ? "anexo-" + anexo.getIdAnexo() : "anexo-" + anexo.getIdAnexo() + "." + ext;
    }

    /** Mapeia a extensão permitida para o MediaType HTTP correspondente. */
    public String detectarMimeType(Anexo anexo) {
        return switch (extrairExtensao(anexo)) {
            case "pdf" -> "application/pdf";
            case "txt" -> "text/plain; charset=utf-8";
            case "png" -> "image/png";
            case "jpg", "jpeg" -> "image/jpeg";
            case "webp" -> "image/webp";
            case "mp3" -> "audio/mpeg";
            case "wav" -> "audio/wav";
            case "mp4" -> "video/mp4";
            case "doc" -> "application/msword";
            case "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            default -> "application/octet-stream";
        };
    }

    private void apagarQuieto(Path arquivo) {
        try {
            Files.deleteIfExists(arquivo);
        } catch (IOException ignorado) {
            // melhor esforco: nao esconder o erro original
        }
    }
}
