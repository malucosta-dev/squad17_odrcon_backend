package com.auditoria.backend.termoacordo;

import com.auditoria.backend.manifestacao.Manifestacao;
import com.auditoria.backend.solucao.Proposta_solucao;
import org.springframework.http.HttpStatus;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * Gera de forma determinística o texto inicial (rascunho) de um Termo de Acordo
 * utilizando exclusivamente informações reais já registradas na manifestação
 * resolvida e na proposta de solução efetiva.
 *
 * Não utiliza IA generativa e não acrescenta cláusulas, valores, prazos, nomes,
 * assinaturas ou compromissos que não estejam presentes nos registros persistidos.
 */
final class GeradorConteudoTermoAcordo {

    private static final DateTimeFormatter FORMATO_DATA_HORA =
            DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    private GeradorConteudoTermoAcordo() {
    }

    static String gerar(Manifestacao manifestacao, Proposta_solucao proposta) {
        if (manifestacao == null || proposta == null) {
            throw new TermoAcordoException(
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "Dados insuficientes para gerar o conteúdo do termo de acordo."
            );
        }

        String protocolo = normalizarObrigatorio(
                manifestacao.getProtocoloUnico(),
                "A manifestação não possui protocolo registrado para gerar o termo de acordo."
        );

        String relato = selecionarRelato(manifestacao);
        String solucao = normalizarObrigatorio(
                proposta.getDescricaoProposta(),
                "A proposta de solução vinculada não possui descrição registrada para gerar o termo de acordo."
        );

        StringBuilder texto = new StringBuilder();
        texto.append("TERMO DE ACORDO\n\n");

        texto.append("1. IDENTIFICAÇÃO DA MANIFESTAÇÃO\n");
        texto.append("Protocolo: ").append(protocolo).append('\n');

        if (possuiTexto(manifestacao.getTipo())) {
            texto.append("Tipo: ").append(manifestacao.getTipo().trim()).append('\n');
        }

        if (possuiTexto(manifestacao.getStatus())) {
            texto.append("Status da manifestação: ").append(manifestacao.getStatus().trim()).append('\n');
        }

        if (manifestacao.getAnonimo() != null) {
            texto.append("Modalidade do registro: ")
                    .append(Boolean.TRUE.equals(manifestacao.getAnonimo()) ? "Anônima" : "Identificada")
                    .append('\n');
        }

        if (manifestacao.getCriadoEm() != null) {
            texto.append("Data de registro: ")
                    .append(manifestacao.getCriadoEm().format(FORMATO_DATA_HORA))
                    .append('\n');
        }

        texto.append("\n2. RELATO DA RECLAMAÇÃO\n");
        texto.append(relato).append('\n');

        texto.append("\n3. SOLUÇÃO REGISTRADA\n");
        if (possuiTexto(proposta.getStatusProposta())) {
            texto.append("Status da solução: ").append(proposta.getStatusProposta().trim()).append('\n');
        }

        LocalDateTime dataSolucao = proposta.getAtualizadoEm() != null
                ? proposta.getAtualizadoEm()
                : proposta.getCriadoEm();
        if (dataSolucao != null) {
            texto.append("Data de registro da solução: ")
                    .append(dataSolucao.format(FORMATO_DATA_HORA))
                    .append('\n');
        }

        texto.append("Descrição da solução:\n");
        texto.append(solucao);

        return texto.toString();
    }

    private static String selecionarRelato(Manifestacao manifestacao) {
        if (possuiTexto(manifestacao.getDescricaoTratada())) {
            return manifestacao.getDescricaoTratada().trim();
        }
        if (possuiTexto(manifestacao.getDescricaoOriginal())) {
            return manifestacao.getDescricaoOriginal().trim();
        }
        throw new TermoAcordoException(
                HttpStatus.UNPROCESSABLE_CONTENT,
                "A manifestação não possui relato registrado para gerar o termo de acordo."
        );
    }

    private static String normalizarObrigatorio(String valor, String mensagemErro) {
        if (!possuiTexto(valor)) {
            throw new TermoAcordoException(HttpStatus.UNPROCESSABLE_CONTENT, mensagemErro);
        }
        return valor.trim();
    }

    private static boolean possuiTexto(String valor) {
        return valor != null && !valor.isBlank();
    }
}
