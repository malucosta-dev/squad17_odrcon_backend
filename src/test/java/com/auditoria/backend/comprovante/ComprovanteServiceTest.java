package com.auditoria.backend.comprovante;

import com.auditoria.backend.anexo.Anexo;
import com.auditoria.backend.anexo.AnexoRepository;
import com.auditoria.backend.anexo.AnexoService;
import com.auditoria.backend.auth.UsuarioRepository;
import com.auditoria.backend.manifestacao.Manifestacao;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static com.auditoria.backend.comprovante.ComprovanteFixtures.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ComprovanteServiceTest {

    private static final long LIMITE = 20_000;

    @TempDir
    Path pasta;

    private final List<Anexo> tabela = new ArrayList<>();
    private final AnexoRepository anexos = mock(AnexoRepository.class);
    private final UsuarioRepository usuarios = mock(UsuarioRepository.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final TransacaoFalsa transacao = new TransacaoFalsa();
    private final Manifestacao manifestacao =
            manifestacao(7, 10, 3, "Cobrança indevida na fatura (R$ 50,00) \\ teste", false);
    private ComprovanteService servico;

    @BeforeEach
    void preparar() {
        when(anexos.save(any())).thenAnswer(chamada -> {
            Anexo anexo = chamada.getArgument(0);
            ReflectionTestUtils.setField(anexo, "criadoEmAnexo", LocalDateTime.now());
            tabela.add(anexo);
            return anexo;
        });
        when(anexos.findByIdManifestacao(7)).thenAnswer(chamada -> List.copyOf(tabela));
        when(usuarios.findById(10)).thenReturn(Optional.of(usuario(10, 3)));
        when(jdbc.queryForList(anyString(), eq(String.class), eq(3))).thenReturn(List.of("Empresa Ação Ltda"));
        servico = new ComprovanteService(anexos, new AnexoService(anexos, pasta.toString(), LIMITE),
                usuarios, jdbc, transacao);
    }

    private static MockMultipartFile arquivo(String nome, byte[] conteudo) {
        return new MockMultipartFile("arquivo", nome, "application/pdf", conteudo);
    }

    private static byte[] assinado(byte[] original) {
        byte[] extra = "\n% revisao de assinatura simulada\n%%EOF\n".getBytes();
        byte[] saida = java.util.Arrays.copyOf(original, original.length + extra.length);
        System.arraycopy(extra, 0, saida, original.length, extra.length);
        return saida;
    }

    private long arquivosEmDisco() throws IOException {
        try (Stream<Path> caminhos = Files.walk(pasta)) {
            return caminhos.filter(Files::isRegularFile).count();
        }
    }

    private HttpStatus statusDoErro(Runnable acao) {
        return HttpStatus.valueOf(assertThrows(ResponseStatusException.class, acao::run).getStatusCode().value());
    }

    @Test
    void pdfTrazOsDadosDoRegistroSemInventarDocumento() throws IOException {
        byte[] pdf = servico.original(manifestacao);
        String texto = new String(pdf, Charset.forName("windows-1252"));

        assertTrue(texto.startsWith("%PDF-1.4"));
        for (String esperado : List.of("ODRCON", "João da Conceição \\(Teste\\)", "joao@exemplo.test",
                "CPF: não consta no cadastro", "Protocolo: 123456789", "02/12/2026 14:30:05",
                "Empresa Ação Ltda", "Cobrança indevida", "comprova apenas que a reclamação")) {
            assertTrue(texto.contains(esperado), "faltou: " + esperado);
        }
        Files.write(Path.of("target", "comprovante-exemplo.pdf"), pdf);
    }

    @Test
    void descricaoLongaOcupaMaisDeUmaPagina() throws IOException {
        Manifestacao longa = manifestacao(7, 10, 3,
                "Texto longo com acentuação e emoji 😀. ".repeat(300) + "X".repeat(400), false);
        byte[] pdf = servico.montarPdf(longa);

        assertFalse(new String(pdf, Charset.forName("windows-1252")).contains("/Count 1 "));
        Files.write(Path.of("target", "comprovante-longo.pdf"), pdf);
    }

    @Test
    void originalEhGeradoUmaUnicaVez() throws IOException {
        byte[] primeiro = servico.original(manifestacao);
        byte[] segundo = servico.original(manifestacao);

        assertArrayEquals(primeiro, segundo);
        assertEquals(1, tabela.size());
        assertEquals(1, arquivosEmDisco());
    }

    @Test
    void enviosSaoPreservadosESemValidacaoDeAssinatura() throws IOException {
        byte[] original = servico.original(manifestacao);
        assertFalse(servico.situacao(manifestacao).assinadoRecebido());

        servico.receberAssinado(manifestacao, arquivo("assinado.pdf", assinado(original)));
        servico.receberAssinado(manifestacao, arquivo("assinado-2.pdf", assinado(assinado(original))));

        var situacao = servico.situacao(manifestacao);
        assertTrue(situacao.originalDisponivel());
        assertTrue(situacao.assinadoRecebido());
        assertEquals(2, situacao.totalEnvios());
        assertFalse(situacao.assinaturaValidada());
        assertEquals(3, arquivosEmDisco());
        assertArrayEquals(original, servico.original(manifestacao));
    }

    @Test
    void recusaArquivosInvalidos() throws IOException {
        byte[] original = servico.original(manifestacao);

        assertEquals(HttpStatus.BAD_REQUEST,
                statusDoErro(() -> servico.receberAssinado(manifestacao, null)));
        assertEquals(HttpStatus.BAD_REQUEST,
                statusDoErro(() -> servico.receberAssinado(manifestacao, arquivo("a.pdf", new byte[0]))));
        assertEquals(HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                statusDoErro(() -> servico.receberAssinado(manifestacao, arquivo("a.pdf", "nao sou pdf".getBytes()))));
        assertEquals(HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                statusDoErro(() -> servico.receberAssinado(manifestacao, arquivo("a.txt", assinado(original)))));
        assertEquals(HttpStatus.CONTENT_TOO_LARGE,
                statusDoErro(() -> servico.receberAssinado(manifestacao, arquivo("a.pdf", new byte[(int) LIMITE + 1]))));
        assertEquals(HttpStatus.BAD_REQUEST,
                statusDoErro(() -> servico.receberAssinado(manifestacao, arquivo("a.pdf", original))));
        assertEquals(1, arquivosEmDisco());
    }

    @Test
    void naoAceitaAssinadoAntesDoOriginal() {
        assertEquals(HttpStatus.CONFLICT, statusDoErro(() -> servico.receberAssinado(manifestacao,
                arquivo("a.pdf", "%PDF-1.4 x\n%%EOF".getBytes()))));
    }

    @Test
    void falhaNoBancoNaoDeixaArquivoOrfao() throws IOException {
        doThrow(new IllegalStateException("banco fora")).when(anexos).save(any());

        assertThrows(IllegalStateException.class, () -> servico.original(manifestacao));
        assertEquals(0, arquivosEmDisco());
    }

    @Test
    void falhaNoCommitApagaOArquivo() throws IOException {
        transacao.falharNoCommit = true;

        assertThrows(RuntimeException.class, () -> servico.original(manifestacao));
        assertEquals(0, arquivosEmDisco());
    }

    @Test
    void falhaDeArmazenamentoNaoCriaRegistro() throws IOException {
        Path ocupado = Files.writeString(pasta.resolve("nao-e-pasta"), "x");
        var quebrado = new ComprovanteService(anexos, new AnexoService(anexos, ocupado.toString(), LIMITE),
                usuarios, jdbc, transacao);

        assertThrows(UncheckedIOException.class, () -> quebrado.original(manifestacao));
        assertTrue(tabela.isEmpty());
    }

    @Test
    void originalSumidoDoDiscoNaoEhRecriadoEmSilencio() throws IOException {
        servico.original(manifestacao);
        Files.delete(pasta.resolve(tabela.get(0).getUrlArquivoAnexo()));

        assertThrows(UncheckedIOException.class, () -> servico.original(manifestacao));
        assertEquals(1, tabela.size());
    }

    @Test
    void anexoComumNaoContaComoComprovante() {
        tabela.add(new Anexo(7, "DOCUMENTO", "manifestacao-7/0b7c.pdf"));

        var situacao = servico.situacao(manifestacao);
        assertFalse(situacao.originalDisponivel());
        assertFalse(situacao.assinadoRecebido());
    }
}
