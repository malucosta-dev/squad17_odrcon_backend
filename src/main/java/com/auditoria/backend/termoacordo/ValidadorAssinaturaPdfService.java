package com.auditoria.backend.termoacordo;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.interactive.digitalsignature.PDSignature;
import org.bouncycastle.cert.X509CertificateHolder;
import org.bouncycastle.cms.CMSProcessableByteArray;
import org.bouncycastle.cms.CMSSignedData;
import org.bouncycastle.cms.SignerInformation;
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoVerifierBuilder;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.bouncycastle.util.Store;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.security.Security;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Verifica se o PDF enviado pelo usuário é íntegro e contém assinaturas digitais
 * criptográficas válidas (padrão PAdES / PKCS#7 / CMS, como Gov.br e ICP-Brasil).
 */
@Service
public class ValidadorAssinaturaPdfService {

    static {
        if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
            Security.addProvider(new BouncyCastleProvider());
        }
    }

    private final long tamanhoMaximoBytes;

    public ValidadorAssinaturaPdfService(
            @Value("${odrcon.uploads.max-bytes:10485760}") long tamanhoMaximoBytes
    ) {
        this.tamanhoMaximoBytes = tamanhoMaximoBytes;
    }

    public record AssinaturaPdfInfo(
            String assinante,
            Date dataAssinatura,
            String subFiltro
    ) {}

    public AssinaturaPdfInfo validar(MultipartFile arquivo) {
        return validar(arquivo, 1);
    }

    /**
     * Valida o PDF e exige ao menos {@code minimoAssinaturas} assinaturas digitais
     * criptograficamente íntegras, garantindo que a última assinatura cubra todo o arquivo.
     */
    public AssinaturaPdfInfo validar(MultipartFile arquivo, int minimoAssinaturas) {
        int minimo = Math.max(1, minimoAssinaturas);

        if (arquivo == null || arquivo.isEmpty()) {
            throw new TermoAcordoException(
                    HttpStatus.BAD_REQUEST,
                    "Envie o arquivo PDF do termo de acordo assinado."
            );
        }

        if (arquivo.getSize() > tamanhoMaximoBytes) {
            throw new TermoAcordoException(
                    HttpStatus.CONTENT_TOO_LARGE,
                    "O arquivo PDF excede o limite de " + (tamanhoMaximoBytes / (1024 * 1024)) + " MB."
            );
        }

        String nome = arquivo.getOriginalFilename();
        if (nome == null || !nome.toLowerCase(Locale.ROOT).endsWith(".pdf")) {
            throw new TermoAcordoException(
                    HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                    "Envie o termo assinado em formato PDF (.pdf)."
            );
        }

        byte[] bytes;
        try {
            bytes = arquivo.getBytes();
        } catch (IOException ex) {
            throw new TermoAcordoException(
                    HttpStatus.BAD_REQUEST,
                    "Não foi possível ler o arquivo PDF enviado.",
                    ex
            );
        }

        try (PDDocument documento = Loader.loadPDF(bytes)) {
            List<PDSignature> assinaturas = documento.getSignatureDictionaries();
            if (assinaturas == null || assinaturas.isEmpty()) {
                throw new TermoAcordoException(
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        "O arquivo PDF enviado não possui assinatura digital detectada. "
                                + "Assine o documento em uma ferramenta compatível (ex.: Gov.br) antes de enviar."
                );
            }

            List<AssinaturaPdfInfo> validas = new ArrayList<>();
            long maiorFimByteRange = -1L;
            AssinaturaPdfInfo ultimaAssinaturaValida = null;

            for (PDSignature assinatura : assinaturas) {
                if (assinatura == null) continue;
                AssinaturaValidada resultado = validarAssinaturaIndividual(assinatura, bytes);
                if (resultado != null) {
                    validas.add(resultado.info());
                    if (resultado.fimByteRange() > maiorFimByteRange) {
                        maiorFimByteRange = resultado.fimByteRange();
                        ultimaAssinaturaValida = resultado.info();
                    }
                }
            }

            if (validas.isEmpty() || maiorFimByteRange != bytes.length || ultimaAssinaturaValida == null) {
                throw new TermoAcordoException(
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        "A assinatura digital do PDF não pôde ser validada ou o documento foi alterado após a assinatura."
                );
            }

            if (validas.size() < minimo) {
                throw new TermoAcordoException(
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        "São necessárias pelo menos " + minimo
                                + " assinaturas digitais válidas no PDF (encontrada(s): " + validas.size()
                                + "). Baixe o PDF já assinado pelo solicitante e adicione a assinatura da empresa sem remover a anterior."
                );
            }

            return ultimaAssinaturaValida;
        } catch (TermoAcordoException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new TermoAcordoException(
                    HttpStatus.BAD_REQUEST,
                    "O arquivo enviado não é um documento PDF válido.",
                    ex
            );
        }
    }

    private AssinaturaValidada validarAssinaturaIndividual(PDSignature assinatura, byte[] pdfBytes) {
        int[] byteRange = assinatura.getByteRange();
        if (!byteRangeValido(byteRange, pdfBytes.length)) {
            return null;
        }

        try {
            byte[] contents = assinatura.getContents(pdfBytes);
            byte[] signedContent = assinatura.getSignedContent(pdfBytes);

            if (contents == null || contents.length == 0 || !possuiByteNaoZero(contents)) {
                return null;
            }
            if (signedContent == null || signedContent.length == 0) {
                return null;
            }

            CMSSignedData cms = construirCms(assinatura.getSubFilter(), signedContent, contents);
            if (cms == null || cms.getSignerInfos() == null || cms.getSignerInfos().size() == 0) {
                return null;
            }

            @SuppressWarnings("unchecked")
            Store<X509CertificateHolder> certificados = cms.getCertificates();
            for (SignerInformation signer : cms.getSignerInfos().getSigners()) {
                @SuppressWarnings("unchecked")
                Collection<X509CertificateHolder> matches = certificados.getMatches(signer.getSID());
                if (matches == null || matches.isEmpty()) {
                    continue;
                }
                X509CertificateHolder cert = matches.iterator().next();
                if (signer.verify(new JcaSimpleSignerInfoVerifierBuilder()
                        .setProvider(BouncyCastleProvider.PROVIDER_NAME)
                        .build(cert))) {
                    String nomeAssinante = assinatura.getName();
                    if (nomeAssinante == null || nomeAssinante.isBlank()) {
                        nomeAssinante = cert.getSubject().toString();
                    }
                    Date data = assinatura.getSignDate() != null ? assinatura.getSignDate().getTime() : null;
                    long fim = (long) byteRange[2] + (long) byteRange[3];
                    return new AssinaturaValidada(
                            new AssinaturaPdfInfo(nomeAssinante, data, assinatura.getSubFilter()),
                            fim
                    );
                }
            }
            return null;
        } catch (Exception ex) {
            return null;
        }
    }

    private CMSSignedData construirCms(String subFilter, byte[] signedContent, byte[] contents) throws Exception {
        if (subFilter != null && subFilter.equalsIgnoreCase("adbe.pkcs7.sha1")) {
            return new CMSSignedData(contents);
        }
        return new CMSSignedData(new CMSProcessableByteArray(signedContent), contents);
    }

    private boolean byteRangeValido(int[] byteRange, int tamanhoPdf) {
        if (byteRange == null || byteRange.length != 4) {
            return false;
        }
        int inicio1 = byteRange[0];
        int tam1 = byteRange[1];
        int inicio2 = byteRange[2];
        int tam2 = byteRange[3];
        if (inicio1 != 0 || tam1 <= 0 || inicio2 <= tam1 || tam2 <= 0) {
            return false;
        }
        return (long) inicio2 + (long) tam2 <= (long) tamanhoPdf;
    }

    private boolean possuiByteNaoZero(byte[] dados) {
        for (byte b : dados) {
            if (b != 0) return true;
        }
        return false;
    }

    private record AssinaturaValidada(AssinaturaPdfInfo info, long fimByteRange) {}
}
