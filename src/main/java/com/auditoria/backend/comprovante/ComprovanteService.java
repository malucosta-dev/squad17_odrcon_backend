package com.auditoria.backend.comprovante;

import com.auditoria.backend.anexo.Anexo;
import com.auditoria.backend.anexo.AnexoRepository;
import com.auditoria.backend.anexo.AnexoService;
import com.auditoria.backend.auth.Usuario;
import com.auditoria.backend.auth.UsuarioRepository;
import com.auditoria.backend.manifestacao.Manifestacao;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Comprovante de envio de reclamacao: PDF gerado pelo sistema e PDF devolvido
 * pelo consumidor. Os dois ficam na tabela anexo e sao distinguidos pelo prefixo
 * do nome do arquivo, que so o servidor escolhe. Nenhuma assinatura e validada.
 */
@Service
public class ComprovanteService {

    static final String PREFIXO_ORIGINAL = "comprovante-original-";
    static final String PREFIXO_ASSINADO = "comprovante-assinado-";

    private static final DateTimeFormatter DATA_HORA = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss");

    private final AnexoRepository anexoRepository;
    private final AnexoService anexoService;
    private final UsuarioRepository usuarioRepository;
    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate novaTransacao;

    public ComprovanteService(AnexoRepository anexoRepository,
                              AnexoService anexoService,
                              UsuarioRepository usuarioRepository,
                              JdbcTemplate jdbcTemplate,
                              PlatformTransactionManager transactionManager) {
        this.anexoRepository = anexoRepository;
        this.anexoService = anexoService;
        this.usuarioRepository = usuarioRepository;
        this.jdbcTemplate = jdbcTemplate;
        // Transacao propria: a geracao roda depois do commit da reclamacao.
        this.novaTransacao = new TransactionTemplate(transactionManager);
        this.novaTransacao.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public record Situacao(boolean originalDisponivel,
                           boolean assinadoRecebido,
                           LocalDateTime assinadoEnviadoEm,
                           int totalEnvios,
                           boolean assinaturaValidada) {
    }

    public Situacao situacao(Manifestacao manifestacao) {
        List<Anexo> enviados = doTipo(manifestacao, PREFIXO_ASSINADO);
        return new Situacao(
                !doTipo(manifestacao, PREFIXO_ORIGINAL).isEmpty(),
                !enviados.isEmpty(),
                enviados.isEmpty() ? null : enviados.get(enviados.size() - 1).getCriadoEmAnexo(),
                enviados.size(),
                false); // nao existe validacao de assinatura nesta versao
    }

    /**
     * Devolve o PDF original, gerando-o uma unica vez. synchronized evita duplicar
     * quando ha uma so instancia da aplicacao.
     */
    public synchronized byte[] original(Manifestacao manifestacao) {
        Optional<Anexo> existente = doTipo(manifestacao, PREFIXO_ORIGINAL).stream().findFirst();
        if (existente.isPresent()) {
            // Se o arquivo sumiu do disco, falha: o original nunca e recriado em silencio.
            return anexoService.ler(existente.get());
        }
        byte[] pdf = montarPdf(manifestacao);
        novaTransacao.executeWithoutResult(status ->
                anexoService.salvarDocumento(manifestacao.getIdManifestacao(), PREFIXO_ORIGINAL, pdf));
        return pdf;
    }

    /** Guarda o PDF devolvido pelo consumidor, sem apagar os envios anteriores. */
    public void receberAssinado(Manifestacao manifestacao, MultipartFile arquivo) {
        if (AnexoService.semArquivo(arquivo)) {
            throw erro(HttpStatus.BAD_REQUEST, "Selecione o arquivo PDF assinado.");
        }
        anexoService.validar(arquivo); // limite de tamanho e extensao permitida

        String nome = arquivo.getOriginalFilename();
        byte[] conteudo;
        try {
            conteudo = arquivo.getBytes();
        } catch (IOException e) {
            throw erro(HttpStatus.BAD_REQUEST, "Não foi possível ler o arquivo enviado.");
        }
        if (nome == null || !nome.toLowerCase().endsWith(".pdf") || !pareceUmPdf(conteudo)) {
            throw erro(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "O comprovante assinado precisa ser um PDF válido.");
        }

        Optional<Anexo> original = doTipo(manifestacao, PREFIXO_ORIGINAL).stream().findFirst();
        if (original.isEmpty()) {
            throw erro(HttpStatus.CONFLICT, "Baixe o comprovante original antes de enviar o assinado.");
        }
        if (Arrays.equals(anexoService.ler(original.get()), conteudo)) {
            throw erro(HttpStatus.BAD_REQUEST, "O arquivo enviado é o comprovante original, sem assinatura.");
        }

        novaTransacao.executeWithoutResult(status ->
                anexoService.salvarDocumento(manifestacao.getIdManifestacao(), PREFIXO_ASSINADO, conteudo));
    }

    private static boolean pareceUmPdf(byte[] conteudo) {
        if (conteudo.length < 10) return false;
        String inicio = new String(conteudo, 0, 5, StandardCharsets.ISO_8859_1);
        int tamanhoFim = Math.min(conteudo.length, 1024);
        String fim = new String(conteudo, conteudo.length - tamanhoFim, tamanhoFim, StandardCharsets.ISO_8859_1);
        return "%PDF-".equals(inicio) && fim.contains("%%EOF");
    }

    private List<Anexo> doTipo(Manifestacao manifestacao, String prefixo) {
        return anexoRepository.findByIdManifestacao(manifestacao.getIdManifestacao()).stream()
                .filter(anexo -> nomeDoArquivo(anexo).startsWith(prefixo))
                .sorted(Comparator.comparing(Anexo::getCriadoEmAnexo,
                        Comparator.nullsFirst(Comparator.naturalOrder())))
                .toList();
    }

    private static String nomeDoArquivo(Anexo anexo) {
        String caminho = anexo.getUrlArquivoAnexo();
        return caminho.substring(caminho.lastIndexOf('/') + 1);
    }

    byte[] montarPdf(Manifestacao m) {
        Usuario consumidor = usuarioRepository.findById(m.getIdSolicitante())
                .orElseThrow(() -> new IllegalStateException("Solicitante da reclamacao nao encontrado."));
        String empresa = nome("SELECT nome_empresa FROM public.empresas WHERE id_empresa = ?", m.getIdEmpresa());
        String unidade = m.getIdUnidade() == null ? null
                : nome("SELECT nome_unidade FROM public.unidade WHERE id_unidade = ?", m.getIdUnidade());

        PdfSimples pdf = new PdfSimples();
        pdf.titulo("ODRCON");
        pdf.paragrafo("Sistema de manifestações");
        pdf.espaco(6);
        pdf.linhaHorizontal();
        pdf.secao("COMPROVANTE DE ENVIO DE RECLAMAÇÃO");

        pdf.secao("Consumidor");
        pdf.paragrafo("Nome: " + consumidor.getNomeUsuario());
        pdf.paragrafo("E-mail da conta: " + consumidor.getEmailUsuario());
        pdf.paragrafo("CPF: não consta no cadastro");

        pdf.secao("Registro");
        pdf.paragrafo("Protocolo: " + m.getProtocoloUnico());
        pdf.paragrafo("Registrada em: "
                + (m.getCriadoEm() == null ? "não informado" : DATA_HORA.format(m.getCriadoEm()))
                + " (horário do servidor)");
        pdf.paragrafo("Empresa: " + empresa);
        if (unidade != null) {
            pdf.paragrafo("Unidade: " + unidade);
        }
        pdf.paragrafo("Canal: " + m.getCanal());

        pdf.secao("Descrição da reclamação");
        pdf.paragrafo(m.getDescricaoOriginal());

        pdf.espaco(14);
        pdf.linhaHorizontal();
        pdf.paragrafo("Este documento comprova apenas que a reclamação foi registrada e enviada à plataforma. "
                + "Não é um acordo, contrato, aceite de proposta nem concordância entre consumidor e empresa.");
        return pdf.gerar();
    }

    private String nome(String sql, Integer id) {
        return jdbcTemplate.queryForList(sql, String.class, id).stream()
                .findFirst()
                .orElse("não informado");
    }

    private static ResponseStatusException erro(HttpStatus status, String mensagem) {
        return new ResponseStatusException(status, mensagem);
    }
}
