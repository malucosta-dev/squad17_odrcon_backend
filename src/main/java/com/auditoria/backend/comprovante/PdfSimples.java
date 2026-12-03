package com.auditoria.backend.comprovante;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Gerador minimo de PDF A4 somente com texto (Helvetica, acentos em WinAnsi).
 * Evita uma dependencia externa. Se o comprovante precisar de imagem ou tabela,
 * vale trocar por uma biblioteca de PDF.
 */
final class PdfSimples {

    private static final Charset WIN_ANSI = Charset.forName("windows-1252");
    private static final int LARGURA = 595;
    private static final int ALTURA = 842;
    private static final int MARGEM = 56;

    private final List<StringBuilder> paginas = new ArrayList<>();
    private int y;

    PdfSimples() {
        novaPagina();
    }

    void titulo(String texto) {
        escrever(texto, 18, true);
    }

    void secao(String texto) {
        espaco(10);
        escrever(texto, 12, true);
        espaco(2);
    }

    void paragrafo(String texto) {
        escrever(texto, 10, false);
    }

    void espaco(int pontos) {
        y -= pontos;
    }

    void linhaHorizontal() {
        paginas.get(paginas.size() - 1).append(String.format(Locale.ROOT,
                "0.5 w %d %d m %d %d l S%n", MARGEM, y, LARGURA - MARGEM, y));
        y -= 8;
    }

    private void escrever(String texto, int tamanho, boolean negrito) {
        for (String bloco : texto.replace("\r", "").replace("\t", " ").split("\n", -1)) {
            for (String linha : quebrar(bloco, tamanho)) {
                if (y - tamanho < MARGEM) {
                    novaPagina();
                }
                y -= tamanho + 4;
                paginas.get(paginas.size() - 1).append("BT /").append(negrito ? "F2" : "F1").append(' ')
                        .append(tamanho).append(" Tf ").append(MARGEM).append(' ').append(y)
                        .append(" Td (").append(escapar(linha)).append(") Tj ET\n");
            }
        }
    }

    private void novaPagina() {
        paginas.add(new StringBuilder());
        y = ALTURA - MARGEM;
    }

    /** Quebra por largura estimada (folgada), partindo palavras maiores que a linha. */
    private static List<String> quebrar(String texto, int tamanho) {
        double maximo = (LARGURA - 2.0 * MARGEM) / tamanho;
        List<String> linhas = new ArrayList<>();
        StringBuilder linha = new StringBuilder();
        double largura = 0;

        for (int i = 0; i < texto.length(); i++) {
            char c = texto.charAt(i);
            linha.append(c);
            largura += larguraEm(c);
            if (largura > maximo) {
                int espaco = linha.lastIndexOf(" ");
                int corte = espaco > 0 ? espaco : linha.length() - 1;
                linhas.add(linha.substring(0, corte));
                String resto = linha.substring(espaco > 0 ? corte + 1 : corte);
                linha = new StringBuilder(resto);
                largura = resto.chars().mapToDouble(r -> larguraEm((char) r)).sum();
            }
        }
        linhas.add(linha.toString());
        return linhas;
    }

    private static double larguraEm(char c) {
        if (" .,:;!|'ijlIft()[]".indexOf(c) >= 0) return 0.34;
        if ("MWm@%".indexOf(c) >= 0) return 0.95;
        if (Character.isUpperCase(c)) return 0.74;
        return 0.58;
    }

    private static String escapar(String texto) {
        // Caracteres fora do WinAnsi (emoji, por exemplo) viram "?".
        String limpo = new String(texto.getBytes(WIN_ANSI), WIN_ANSI);
        StringBuilder saida = new StringBuilder();
        for (int i = 0; i < limpo.length(); i++) {
            char c = limpo.charAt(i);
            if (c == '\\' || c == '(' || c == ')') saida.append('\\');
            if (c >= 32) saida.append(c);
        }
        return saida.toString();
    }

    byte[] gerar() {
        ByteArrayOutputStream pdf = new ByteArrayOutputStream();
        List<Integer> posicoes = new ArrayList<>();
        escreverBytes(pdf, "%PDF-1.4\n");

        // Objetos: 1 catalogo, 2 paginas, 3 e 4 fontes, depois (pagina, conteudo) por folha.
        StringBuilder filhos = new StringBuilder();
        for (int i = 0; i < paginas.size(); i++) {
            filhos.append(5 + i * 2).append(" 0 R ");
        }
        objeto(pdf, posicoes, "<< /Type /Catalog /Pages 2 0 R >>");
        objeto(pdf, posicoes, "<< /Type /Pages /Kids [" + filhos + "] /Count " + paginas.size() + " >>");
        objeto(pdf, posicoes, "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>");
        objeto(pdf, posicoes, "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold /Encoding /WinAnsiEncoding >>");

        for (int i = 0; i < paginas.size(); i++) {
            objeto(pdf, posicoes, "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 " + LARGURA + " " + ALTURA + "]"
                    + " /Resources << /Font << /F1 3 0 R /F2 4 0 R >> >> /Contents " + (6 + i * 2) + " 0 R >>");
            String conteudo = paginas.get(i).toString();
            objeto(pdf, posicoes, "<< /Length " + conteudo.getBytes(WIN_ANSI).length + " >>\nstream\n"
                    + conteudo + "\nendstream");
        }

        int inicioXref = pdf.size();
        escreverBytes(pdf, "xref\n0 " + (posicoes.size() + 1) + "\n0000000000 65535 f \n");
        for (int posicao : posicoes) {
            escreverBytes(pdf, String.format(Locale.ROOT, "%010d 00000 n \n", posicao));
        }
        escreverBytes(pdf, "trailer\n<< /Size " + (posicoes.size() + 1) + " /Root 1 0 R >>\nstartxref\n"
                + inicioXref + "\n%%EOF\n");
        return pdf.toByteArray();
    }

    private static void objeto(ByteArrayOutputStream pdf, List<Integer> posicoes, String corpo) {
        posicoes.add(pdf.size());
        escreverBytes(pdf, posicoes.size() + " 0 obj\n" + corpo + "\nendobj\n");
    }

    private static void escreverBytes(ByteArrayOutputStream saida, String texto) {
        byte[] bytes = texto.getBytes(texto.startsWith("%PDF") ? StandardCharsets.US_ASCII : WIN_ANSI);
        saida.writeBytes(bytes);
    }
}
