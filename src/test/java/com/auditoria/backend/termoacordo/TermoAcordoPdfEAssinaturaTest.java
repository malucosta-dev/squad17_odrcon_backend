package com.auditoria.backend.termoacordo;

import com.auditoria.backend.anexo.Anexo;
import com.auditoria.backend.anexo.AnexoRepository;
import com.auditoria.backend.anexo.AnexoService;
import com.auditoria.backend.auth.Usuario;
import com.auditoria.backend.auth.UsuarioRepository;
import com.auditoria.backend.manifestacao.Manifestacao;
import com.auditoria.backend.manifestacao.ManifestacaoRepository;
import com.auditoria.backend.solucao.Proposta_solucao;
import com.auditoria.backend.solucao.Proposta_solucaoRepository;
import com.auditoria.backend.solucao.SolucaoController;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.interactive.digitalsignature.PDSignature;
import org.apache.pdfbox.pdmodel.interactive.digitalsignature.SignatureInterface;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.X509CertificateHolder;
import org.bouncycastle.cert.jcajce.JcaCertStore;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.cms.CMSProcessableByteArray;
import org.bouncycastle.cms.CMSSignedData;
import org.bouncycastle.cms.CMSSignedDataGenerator;
import org.bouncycastle.cms.jcajce.JcaSignerInfoGeneratorBuilder;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.bouncycastle.operator.ContentSigner;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.math.BigInteger;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Security;
import java.security.cert.X509Certificate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class TermoAcordoPdfEAssinaturaTest {

    static {
        if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
            Security.addProvider(new BouncyCastleProvider());
        }
    }

    @Test
    void reclamacaoAnonimaNaoGeraTermoENaoEntraEmAguardandoAssinatura() {
        Proposta_solucaoRepository solucaoRepo = mock(Proposta_solucaoRepository.class);
        ManifestacaoRepository manifestacaoRepo = mock(ManifestacaoRepository.class);
        UsuarioRepository usuarioRepo = mock(UsuarioRepository.class);
        TermoAcordoRepository termoRepo = mock(TermoAcordoRepository.class);

        Manifestacao anonima = new Manifestacao(
                88, 1, 3, null, null, "RECLAMACAO", "EM_ACORDO", null,
                "Relato anônimo", null, "{\"desejaAcordo\":true}", null, 0,
                null, null, null, null, "WEB", "333444555", true, "PENDENTE", null
        );
        Proposta_solucao proposta = new Proposta_solucao(
                600, anonima, "Solução", true, "PENDENTE", null, null
        );

        when(solucaoRepo.findById(600)).thenReturn(Optional.of(proposta));
        when(solucaoRepo.findByManifestacao_IdManifestacao(88)).thenReturn(List.of(proposta));
        when(solucaoRepo.save(any(Proposta_solucao.class))).thenAnswer(i -> i.getArgument(0));
        when(manifestacaoRepo.save(any(Manifestacao.class))).thenAnswer(i -> i.getArgument(0));

        Usuario admin = mock(Usuario.class);
        when(admin.getIdUsuario()).thenReturn(10);
        when(admin.getIdEmpresa()).thenReturn(3);
        when(admin.getAtivo()).thenReturn(true);
        when(usuarioRepo.findById(10)).thenReturn(Optional.of(admin));

        Authentication authAdmin = UsernamePasswordAuthenticationToken.authenticated(
                "3:10", null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))
        );

        TermoAcordoService termoService = new TermoAcordoService(
                termoRepo, manifestacaoRepo, solucaoRepo, usuarioRepo
        );
        SolucaoController solucaoController = new SolucaoController(
                solucaoRepo, manifestacaoRepo, usuarioRepo, termoService
        );

        var resp = solucaoController.aceitarProposta(600, authAdmin);
        assertEquals(HttpStatus.OK, resp.getStatusCode());
        assertEquals("RESOLVIDA", anonima.getStatus());
        verify(termoRepo, never()).saveAndFlush(any());

        TermoAcordoException ex = assertThrows(
                TermoAcordoException.class,
                () -> termoService.garantirTermoEmitidoParaManifestacao(anonima, proposta)
        );
        assertEquals(HttpStatus.CONFLICT, ex.getStatus());
    }

    @Test
    void geraPdfFormalERejeitaPdfSemAssinatura() throws Exception {
        Manifestacao manifestacao = new Manifestacao(
                10, 1, 3, 20, 10, "RECLAMACAO", "AGUARDANDO_ASSINATURA", null,
                "Cobrança indevida em duplicidade.", null, "{\"desejaAcordo\":true}", null, 0,
                null, null, LocalDateTime.of(2026, 12, 1, 10, 0), null,
                "WEB", "475217179", false, "PENDENTE", null
        );
        Proposta_solucao proposta = new Proposta_solucao(
                70, manifestacao, "Estorno integral em 3 dias úteis.", true, "ACEITA",
                LocalDateTime.of(2026, 12, 2, 14, 0), LocalDateTime.of(2026, 12, 2, 14, 0)
        );

        String conteudo = GeradorConteudoTermoAcordo.gerar(
                manifestacao, proposta, "Empresa Teste", "Maria Solicitante"
        );
        OffsetDateTime agora = OffsetDateTime.now(ZoneOffset.UTC);
        TermoAcordo termo = new TermoAcordo(
                15, 70, 10, null, 1, conteudo, StatusTermoAcordo.EMITIDO,
                agora, agora, agora, null
        );

        byte[] pdfBytes = GeradorPdfTermoAcordo.gerarPdf(termo, manifestacao);
        assertTrue(pdfBytes.length > 500);

        try (PDDocument doc = Loader.loadPDF(pdfBytes)) {
            assertTrue(doc.getNumberOfPages() >= 1);
            assertTrue(doc.getSignatureDictionaries().isEmpty());
        }

        ValidadorAssinaturaPdfService validador = new ValidadorAssinaturaPdfService(10_485_760L);
        MockMultipartFile pdfSemAssinatura = new MockMultipartFile(
                "arquivo", "termo.pdf", "application/pdf", pdfBytes
        );
        TermoAcordoException ex = assertThrows(
                TermoAcordoException.class,
                () -> validador.validar(pdfSemAssinatura)
        );
        assertEquals(HttpStatus.UNPROCESSABLE_CONTENT, ex.getStatus());
    }

    @Test
    void fluxoSequencialDeDuasAssinaturasUsuarioDepoisEquipeMarcaComoResolvida(@TempDir Path pasta) throws Exception {
        Manifestacao manifestacao = new Manifestacao(
                10, 1, 3, 20, 10, "RECLAMACAO", "AGUARDANDO_ASSINATURA", null,
                "Cobrança indevida em duplicidade.", null, "{\"desejaAcordo\":true}", null, 0,
                null, null, LocalDateTime.of(2026, 12, 1, 10, 0), null,
                "WEB", "475217179", false, "PENDENTE", null
        );
        Proposta_solucao proposta = new Proposta_solucao(
                70, manifestacao, "Estorno integral em 3 dias úteis.", true, "ACEITA",
                LocalDateTime.of(2026, 12, 2, 14, 0), LocalDateTime.of(2026, 12, 2, 14, 0)
        );

        String conteudo = GeradorConteudoTermoAcordo.gerar(manifestacao, proposta, "Empresa Teste", "Cliente");
        OffsetDateTime agora = OffsetDateTime.now(ZoneOffset.UTC);
        TermoAcordo termo = new TermoAcordo(
                15, 70, 10, null, 1, conteudo, StatusTermoAcordo.EMITIDO,
                agora, agora, agora, null
        );

        byte[] pdfOriginal = GeradorPdfTermoAcordo.gerarPdf(termo, manifestacao);
        byte[] pdfAssinadoUsuario = assinarPdfComCertificado(pdfOriginal, "CN=Solicitante Teste ODRCON");
        byte[] pdfAssinadoAmbos = assinarPdfComCertificado(pdfAssinadoUsuario, "CN=Admin Empresa ODRCON");

        // Adulteração deve falhar
        byte[] pdfAdulterado = pdfAssinadoUsuario.clone();
        pdfAdulterado[10] = (byte) (pdfAdulterado[10] ^ 0xFF);
        ValidadorAssinaturaPdfService validador = new ValidadorAssinaturaPdfService(10_485_760L);
        assertThrows(TermoAcordoException.class, () -> validador.validar(
                new MockMultipartFile("arquivo", "adulterado.pdf", "application/pdf", pdfAdulterado), 1
        ));

        TermoAcordoRepository termoRepo = mock(TermoAcordoRepository.class);
        ManifestacaoRepository manifestacaoRepo = mock(ManifestacaoRepository.class);
        Proposta_solucaoRepository propostaRepo = mock(Proposta_solucaoRepository.class);
        UsuarioRepository usuarioRepo = mock(UsuarioRepository.class);
        AnexoRepository anexoRepo = mock(AnexoRepository.class);

        AtomicInteger seqAnexo = new AtomicInteger(775);
        when(anexoRepo.save(any(Anexo.class))).thenAnswer(inv -> {
            Anexo a = inv.getArgument(0);
            var field = Anexo.class.getDeclaredField("idAnexo");
            field.setAccessible(true);
            field.set(a, seqAnexo.incrementAndGet());
            return a;
        });

        AnexoService anexoService = new AnexoService(anexoRepo, pasta.toString(), 10_485_760L);
        TermoAcordoService service = new TermoAcordoService(
                termoRepo, manifestacaoRepo, propostaRepo, usuarioRepo,
                anexoService, validador, null
        );

        Usuario cliente = mock(Usuario.class);
        when(cliente.getIdUsuario()).thenReturn(20);
        when(cliente.getIdEmpresa()).thenReturn(3);
        when(cliente.getAtivo()).thenReturn(true);
        when(cliente.getPerfilUsuario()).thenReturn("CLIENTE");
        when(usuarioRepo.findById(20)).thenReturn(Optional.of(cliente));

        Usuario admin = mock(Usuario.class);
        when(admin.getIdUsuario()).thenReturn(10);
        when(admin.getIdEmpresa()).thenReturn(3);
        when(admin.getAtivo()).thenReturn(true);
        when(admin.getPerfilUsuario()).thenReturn("ADMIN");
        when(usuarioRepo.findById(10)).thenReturn(Optional.of(admin));

        when(termoRepo.findById(15)).thenReturn(Optional.of(termo));
        when(manifestacaoRepo.findById(10)).thenReturn(Optional.of(manifestacao));
        when(termoRepo.saveAndFlush(any(TermoAcordo.class))).thenAnswer(i -> i.getArgument(0));
        when(manifestacaoRepo.save(any(Manifestacao.class))).thenAnswer(i -> i.getArgument(0));

        Authentication authCliente = UsernamePasswordAuthenticationToken.authenticated(
                "3:20", null, List.of(new SimpleGrantedAuthority("ROLE_CLIENTE"))
        );
        Authentication authAdmin = UsernamePasswordAuthenticationToken.authenticated(
                "3:10", null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))
        );

        MockMultipartFile arquivoUsuario = new MockMultipartFile(
                "arquivo", "termo-usuario.pdf", "application/pdf", pdfAssinadoUsuario
        );
        MockMultipartFile arquivoAmbos = new MockMultipartFile(
                "arquivo", "termo-final.pdf", "application/pdf", pdfAssinadoAmbos
        );

        // 0. Equipe não pode enviar antes do usuário
        TermoAcordoException exOrdem = assertThrows(
                TermoAcordoException.class,
                () -> service.enviarTermoAssinado(15, arquivoAmbos, authAdmin)
        );
        assertEquals(HttpStatus.CONFLICT, exOrdem.getStatus());

        // 1. Usuário envia sua assinatura -> muda para AGUARDANDO_EQUIPE, mantém AGUARDANDO_ASSINATURA
        TermoAcordoResponse aposUsuario = service.enviarTermoAssinado(15, arquivoUsuario, authCliente);
        assertEquals("AGUARDANDO_EQUIPE", aposUsuario.etapaAssinatura());
        assertEquals(776, aposUsuario.idAnexoPdfUsuario());
        assertNull(aposUsuario.idAnexoPdf());
        assertEquals("Solicitante Teste ODRCON", aposUsuario.assinanteUsuario());
        assertEquals("AGUARDANDO_ASSINATURA", manifestacao.getStatus());

        // 1.1. Usuário não pode reenviar na etapa da empresa
        assertEquals(HttpStatus.CONFLICT, assertThrows(
                TermoAcordoException.class,
                () -> service.enviarTermoAssinado(15, arquivoUsuario, authCliente)
        ).getStatus());

        // 2. Equipe não pode enviar PDF com apenas 1 assinatura
        assertEquals(HttpStatus.UNPROCESSABLE_CONTENT, assertThrows(
                TermoAcordoException.class,
                () -> service.enviarTermoAssinado(15, arquivoUsuario, authAdmin)
        ).getStatus());

        // 2.1 Equipe envia PDF com as 2 assinaturas -> CONCLUIDA e manifestação RESOLVIDA
        TermoAcordoResponse aposAdmin = service.enviarTermoAssinado(15, arquivoAmbos, authAdmin);
        assertEquals("CONCLUIDA", aposAdmin.etapaAssinatura());
        assertEquals(776, aposAdmin.idAnexoPdfUsuario());
        assertEquals(777, aposAdmin.idAnexoPdf());
        assertEquals("Admin Empresa ODRCON", aposAdmin.assinanteEquipe());
        assertEquals("RESOLVIDA", manifestacao.getStatus());
    }

    private byte[] assinarPdfComCertificado(byte[] pdfBytes, String subjectDn) throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        KeyPair kp = kpg.generateKeyPair();
        PrivateKey privateKey = kp.getPrivate();

        Date inicio = new Date(System.currentTimeMillis() - 60_000);
        Date fim = new Date(System.currentTimeMillis() + 86_400_000L);
        X500Name owner = new X500Name(subjectDn);
        X509CertificateHolder certHolder = new JcaX509v3CertificateBuilder(
                owner, BigInteger.valueOf(System.nanoTime()), inicio, fim, owner, kp.getPublic()
        ).build(new JcaContentSignerBuilder("SHA256withRSA").build(privateKey));
        X509Certificate cert = new JcaX509CertificateConverter()
                .setProvider(BouncyCastleProvider.PROVIDER_NAME)
                .getCertificate(certHolder);

        try (PDDocument doc = Loader.loadPDF(pdfBytes);
             ByteArrayOutputStream saida = new ByteArrayOutputStream()) {
            PDSignature sig = new PDSignature();
            sig.setFilter(PDSignature.FILTER_ADOBE_PPKLITE);
            sig.setSubFilter(PDSignature.SUBFILTER_ADBE_PKCS7_DETACHED);
            sig.setName(subjectDn.replaceFirst("^CN=", ""));
            sig.setSignDate(Calendar.getInstance());

            SignatureInterface signatureInterface = (InputStream content) -> {
                try {
                    byte[] dados = content.readAllBytes();
                    CMSSignedDataGenerator gen = new CMSSignedDataGenerator();
                    ContentSigner signer = new JcaContentSignerBuilder("SHA256withRSA")
                            .setProvider(BouncyCastleProvider.PROVIDER_NAME)
                            .build(privateKey);
                    gen.addSignerInfoGenerator(new JcaSignerInfoGeneratorBuilder(
                            new JcaDigestCalculatorProviderBuilder()
                                    .setProvider(BouncyCastleProvider.PROVIDER_NAME)
                                    .build()
                    ).build(signer, cert));
                    gen.addCertificates(new JcaCertStore(List.of(cert)));
                    CMSSignedData signedData = gen.generate(new CMSProcessableByteArray(dados), false);
                    return signedData.getEncoded();
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            };

            doc.addSignature(sig, signatureInterface);
            doc.saveIncremental(saida);
            return saida.toByteArray();
        }
    }
}
