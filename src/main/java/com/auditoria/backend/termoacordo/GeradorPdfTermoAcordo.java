package com.auditoria.backend.termoacordo;

import com.auditoria.backend.manifestacao.Manifestacao;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * Gera um documento PDF A4 formal para o Termo de Acordo, pronto para download
 * e assinatura digital em ferramentas compatíveis (ex.: Gov.br, Adobe Sign, ICP-Brasil).
 */
final class GeradorPdfTermoAcordo {

    private static final float MARGEM_X = 54f;
    private static final float MARGEM_SUPERIOR = 56f;
    private static final float MARGEM_INFERIOR = 58f;
    private static final float LARGURA_UTIL = PDRectangle.A4.getWidth() - (MARGEM_X * 2);
    private static final float ENTRELINHA = 15f;

    private static final DateTimeFormatter FORMATO_EMISSAO =
            DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    private GeradorPdfTermoAcordo() {
    }

    static byte[] gerarPdf(TermoAcordo termo, Manifestacao manifestacao) {
        PDFont fonteRegular = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
        PDFont fonteNegrito = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
        PDFont fonteItalico = new PDType1Font(Standard14Fonts.FontName.HELVETICA_OBLIQUE);

        String protocolo = manifestacao != null && manifestacao.getProtocoloUnico() != null
                ? manifestacao.getProtocoloUnico()
                : String.valueOf(termo.getIdManifestacao());

        try (PDDocument doc = new PDDocument();
             ByteArrayOutputStream saida = new ByteArrayOutputStream()) {

            CursorPdf cursor = new CursorPdf(doc, fonteRegular, fonteNegrito, fonteItalico, protocolo);
            cursor.iniciarPagina();

            // Cabeçalho institucional
            cursor.escreverCaixaCabecalho(
                    "ODRCON — RESOLUÇÃO ONLINE DE CONFLITOS",
                    "TERMO DE ACORDO FORMAL",
                    "Protocolo: " + protocolo
                            + "   |   Versão: " + termo.getVersao()
                            + "   |   Status: " + formatarStatusTermo(termo.getStatusTermo())
                            + formatarDataEmissao(termo.getEmitidoEm())
            );

            // Corpo do texto formal dividido por parágrafos e títulos numerados
            String conteudo = termo.getConteudo() == null ? "" : termo.getConteudo();
            String[] linhasOriginais = conteudo.replace("\r\n", "\n").split("\n", -1);

            for (int i = 0; i < linhasOriginais.length; i++) {
                String linha = sanitizarTextoPdf(linhasOriginais[i]).trim();
                if (linha.isEmpty()) {
                    cursor.pularEspaco(7f);
                    continue;
                }

                // Evita duplicar o título principal já impresso no cabeçalho
                if (i <= 2 && (linha.startsWith("TERMO DE ACORDO") || linha.startsWith("Plataforma ODRCON"))) {
                    continue;
                }

                if (ehTituloSecao(linha)) {
                    cursor.pularEspaco(6f);
                    cursor.escreverTituloSecao(linha);
                } else {
                    cursor.escreverParagrafo(linha, 10.5f, fonteRegular);
                }
            }

            // Bloco formal de assinatura digital
            cursor.garantirEspaco(115f);
            cursor.pularEspaco(14f);
            cursor.escreverTituloSecao("5. ASSINATURA DIGITAL");
            cursor.escreverParagrafo(
                    "Documento emitido eletronicamente para assinatura digital do solicitante/partes. "
                            + "Após assinar este PDF (por exemplo, via Assinador Gov.br), envie o arquivo assinado "
                            + "na página da manifestação no sistema ODRCON.",
                    9.5f,
                    fonteItalico
            );
            cursor.pularEspaco(24f);
            cursor.desenharLinhaAssinatura("Assinatura Digital — Protocolo " + protocolo);

            cursor.fecharPaginaAtual();
            cursor.escreverRodapes();

            doc.save(saida);
            return saida.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException("Não foi possível gerar o PDF do termo de acordo.", ex);
        }
    }

    private static boolean ehTituloSecao(String linha) {
        return linha.matches("^[1-9]\\.\\s+[A-ZÁÉÍÓÚÂÊÔÃÕÇ].*");
    }

    private static String formatarStatusTermo(StatusTermoAcordo status) {
        if (status == null) return "Rascunho";
        return switch (status) {
            case RASCUNHO -> "Rascunho";
            case EMITIDO -> "Emitido";
            case CANCELADO -> "Cancelado";
        };
    }

    private static String formatarDataEmissao(OffsetDateTime emitidoEm) {
        if (emitidoEm == null) return "";
        return "   |   Emitido em: " + emitidoEm.atZoneSameInstant(ZoneId.systemDefault()).format(FORMATO_EMISSAO);
    }

    /**
     * Substitui caracteres fora de WinAnsiEncoding para evitar falha no PDType1Font Helvetica.
     */
    private static String sanitizarTextoPdf(String texto) {
        if (texto == null) return "";
        StringBuilder sb = new StringBuilder(texto.length());
        for (int i = 0; i < texto.length(); i++) {
            char c = texto.charAt(i);
            if (c == '\t') {
                sb.append("    ");
            } else if (c == '—' || c == '–') {
                sb.append('-');
            } else if (c == '“' || c == '”') {
                sb.append('"');
            } else if (c == '‘' || c == '’') {
                sb.append('\'');
            } else if (c == '★') {
                sb.append('*');
            } else if (c >= 32 && c <= 255) {
                sb.append(c);
            } else if (c >= 0x20) {
                sb.append(' ');
            }
        }
        return sb.toString();
    }

    private static List<String> quebrarLinhas(String texto, PDFont fonte, float tamanho, float larguraMax) throws IOException {
        List<String> resultado = new ArrayList<>();
        String[] palavras = texto.split("\\s+");
        StringBuilder linhaAtual = new StringBuilder();

        for (String palavra : palavras) {
            if (palavra.isEmpty()) continue;
            String tentativa = linhaAtual.isEmpty() ? palavra : linhaAtual + " " + palavra;
            float largura = fonte.getStringWidth(tentativa) / 1000f * tamanho;

            if (largura <= larguraMax) {
                linhaAtual.setLength(0);
                linhaAtual.append(tentativa);
            } else {
                if (!linhaAtual.isEmpty()) {
                    resultado.add(linhaAtual.toString());
                    linhaAtual.setLength(0);
                }
                // Quebra palavras muito longas (ex.: URLs ou códigos sem espaço)
                String restante = palavra;
                while ((fonte.getStringWidth(restante) / 1000f * tamanho) > larguraMax && restante.length() > 1) {
                    int corte = restante.length() - 1;
                    while (corte > 1 && (fonte.getStringWidth(restante.substring(0, corte)) / 1000f * tamanho) > larguraMax) {
                        corte--;
                    }
                    resultado.add(restante.substring(0, corte));
                    restante = restante.substring(corte);
                }
                linhaAtual.append(restante);
            }
        }

        if (!linhaAtual.isEmpty()) {
            resultado.add(linhaAtual.toString());
        }
        if (resultado.isEmpty()) {
            resultado.add("");
        }
        return resultado;
    }

    private static final class CursorPdf {
        private final PDDocument doc;
        private final PDFont fonteRegular;
        private final PDFont fonteNegrito;
        private final PDFont fonteItalico;
        private final String protocolo;
        private PDPage paginaAtual;
        private PDPageContentStream stream;
        private float y;

        CursorPdf(PDDocument doc, PDFont fonteRegular, PDFont fonteNegrito, PDFont fonteItalico, String protocolo) {
            this.doc = doc;
            this.fonteRegular = fonteRegular;
            this.fonteNegrito = fonteNegrito;
            this.fonteItalico = fonteItalico;
            this.protocolo = protocolo;
        }

        void iniciarPagina() throws IOException {
            fecharPaginaAtual();
            paginaAtual = new PDPage(PDRectangle.A4);
            doc.addPage(paginaAtual);
            stream = new PDPageContentStream(doc, paginaAtual);
            y = PDRectangle.A4.getHeight() - MARGEM_SUPERIOR;
        }

        void fecharPaginaAtual() throws IOException {
            if (stream != null) {
                stream.close();
                stream = null;
            }
        }

        void garantirEspaco(float alturaNecessaria) throws IOException {
            if (y - alturaNecessaria < MARGEM_INFERIOR) {
                iniciarPagina();
            }
        }

        void pularEspaco(float pontos) throws IOException {
            if (y - pontos < MARGEM_INFERIOR) {
                iniciarPagina();
            } else {
                y -= pontos;
            }
        }

        void escreverCaixaCabecalho(String subtitulo, String titulo, String meta) throws IOException {
            float alturaCaixa = 66f;
            garantirEspaco(alturaCaixa + 16f);

            float topo = y;
            float base = topo - alturaCaixa;

            stream.setNonStrokingColor(new Color(245, 245, 245));
            stream.addRect(MARGEM_X, base, LARGURA_UTIL, alturaCaixa);
            stream.fill();

            stream.setStrokingColor(new Color(34, 34, 34));
            stream.setLineWidth(1.2f);
            stream.addRect(MARGEM_X, base, LARGURA_UTIL, alturaCaixa);
            stream.stroke();

            stream.setNonStrokingColor(new Color(85, 85, 85));
            stream.beginText();
            stream.setFont(fonteNegrito, 8.5f);
            stream.newLineAtOffset(MARGEM_X + 12f, topo - 16f);
            stream.showText(sanitizarTextoPdf(subtitulo));
            stream.endText();

            stream.setNonStrokingColor(new Color(20, 20, 20));
            stream.beginText();
            stream.setFont(fonteNegrito, 14f);
            stream.newLineAtOffset(MARGEM_X + 12f, topo - 35f);
            stream.showText(sanitizarTextoPdf(titulo));
            stream.endText();

            stream.setNonStrokingColor(new Color(70, 70, 70));
            stream.beginText();
            stream.setFont(fonteRegular, 9f);
            stream.newLineAtOffset(MARGEM_X + 12f, topo - 53f);
            stream.showText(sanitizarTextoPdf(meta));
            stream.endText();

            stream.setNonStrokingColor(Color.BLACK);
            y = base - 18f;
        }

        void escreverTituloSecao(String titulo) throws IOException {
            garantirEspaco(24f);
            stream.setNonStrokingColor(new Color(34, 34, 34));
            stream.beginText();
            stream.setFont(fonteNegrito, 11f);
            stream.newLineAtOffset(MARGEM_X, y);
            stream.showText(sanitizarTextoPdf(titulo));
            stream.endText();

            y -= 5f;
            stream.setStrokingColor(new Color(200, 200, 200));
            stream.setLineWidth(0.75f);
            stream.moveTo(MARGEM_X, y);
            stream.lineTo(MARGEM_X + LARGURA_UTIL, y);
            stream.stroke();

            stream.setNonStrokingColor(Color.BLACK);
            y -= 14f;
        }

        void escreverParagrafo(String texto, float tamanho, PDFont fonte) throws IOException {
            List<String> linhas = quebrarLinhas(sanitizarTextoPdf(texto), fonte, tamanho, LARGURA_UTIL);
            stream.setNonStrokingColor(new Color(34, 34, 34));
            for (String linha : linhas) {
                garantirEspaco(ENTRELINHA);
                stream.beginText();
                stream.setFont(fonte, tamanho);
                stream.newLineAtOffset(MARGEM_X, y);
                stream.showText(linha);
                stream.endText();
                y -= ENTRELINHA;
            }
        }

        void desenharLinhaAssinatura(String legenda) throws IOException {
            garantirEspaco(36f);
            float larguraLinha = 270f;
            stream.setStrokingColor(new Color(60, 60, 60));
            stream.setLineWidth(0.8f);
            stream.moveTo(MARGEM_X, y);
            stream.lineTo(MARGEM_X + larguraLinha, y);
            stream.stroke();

            y -= 13f;
            stream.setNonStrokingColor(new Color(80, 80, 80));
            stream.beginText();
            stream.setFont(fonteRegular, 9f);
            stream.newLineAtOffset(MARGEM_X, y);
            stream.showText(sanitizarTextoPdf(legenda));
            stream.endText();
            y -= 14f;
        }

        void escreverRodapes() throws IOException {
            int totalPaginas = doc.getNumberOfPages();
            for (int i = 0; i < totalPaginas; i++) {
                PDPage page = doc.getPage(i);
                try (PDPageContentStream rodapeStream = new PDPageContentStream(
                        doc, page, PDPageContentStream.AppendMode.APPEND, true, true)) {
                    rodapeStream.setStrokingColor(new Color(220, 220, 220));
                    rodapeStream.setLineWidth(0.5f);
                    rodapeStream.moveTo(MARGEM_X, 38f);
                    rodapeStream.lineTo(MARGEM_X + LARGURA_UTIL, 38f);
                    rodapeStream.stroke();

                    rodapeStream.setNonStrokingColor(new Color(110, 110, 110));
                    rodapeStream.beginText();
                    rodapeStream.setFont(fonteRegular, 8f);
                    rodapeStream.newLineAtOffset(MARGEM_X, 25f);
                    rodapeStream.showText(sanitizarTextoPdf(
                            "ODRCON · Termo de Acordo · Protocolo " + protocolo
                                    + " · Página " + (i + 1) + " de " + totalPaginas
                    ));
                    rodapeStream.endText();
                }
            }
        }
    }
}
