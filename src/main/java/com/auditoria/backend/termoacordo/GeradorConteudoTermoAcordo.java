package com.auditoria.backend.termoacordo;

import com.auditoria.backend.manifestacao.Manifestacao;
import com.auditoria.backend.solucao.Proposta_solucao;
import org.springframework.http.HttpStatus;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * Gera de forma determinística o texto formal de um Termo de Acordo
 * utilizando exclusivamente informações reais já registradas na manifestação,
 * na proposta de solução vinculada e, quando informados, nos cadastros da empresa
 * e do solicitante identificado.
 */
final class GeradorConteudoTermoAcordo {

    private static final DateTimeFormatter FORMATO_DATA_HORA =
            DateTimeFormatter.ofPattern("dd/MM/yyyy 'às' HH:mm");

    private GeradorConteudoTermoAcordo() {
    }

    static String gerar(Manifestacao manifestacao, Proposta_solucao proposta) {
        return gerar(manifestacao, proposta, null, null);
    }

    static String gerar(
            Manifestacao manifestacao,
            Proposta_solucao proposta,
            String nomeEmpresa,
            String nomeSolicitante
    ) {
        if (manifestacao == null || proposta == null) {
            throw new TermoAcordoException(
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "Dados insuficientes para gerar o conteúdo do termo de acordo."
            );
        }

        if (Boolean.TRUE.equals(manifestacao.getAnonimo())) {
            throw new TermoAcordoException(
                    HttpStatus.CONFLICT,
                    "Reclamações anônimas não podem gerar termo de acordo."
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
        texto.append("TERMO DE ACORDO E COMPOSIÇÃO DE MANIFESTAÇÃO\n");
        texto.append("Plataforma ODRCON — Resolução Online de Conflitos\n\n");

        texto.append("1. IDENTIFICAÇÃO DAS PARTES E DO REGISTRO\n");
        texto.append("Protocolo da manifestação: ").append(protocolo).append('\n');
        texto.append("Natureza do registro: ")
                .append(formatarTipo(manifestacao.getTipo()))
                .append('\n');
        texto.append("Modalidade: Identificada\n");

        if (possuiTexto(nomeEmpresa)) {
            texto.append("Empresa envolvida: ").append(nomeEmpresa.trim()).append('\n');
        }
        if (possuiTexto(nomeSolicitante)) {
            texto.append("Solicitante: ").append(nomeSolicitante.trim()).append('\n');
        }
        if (manifestacao.getCriadoEm() != null) {
            texto.append("Data de registro: ")
                    .append(manifestacao.getCriadoEm().format(FORMATO_DATA_HORA))
                    .append('\n');
        }

        texto.append("\n2. OBJETO DA MANIFESTAÇÃO\n");
        texto.append("As partes reconhecem o registro da manifestação vinculada ao protocolo ")
                .append(protocolo)
                .append(", cujo teor encontra-se consolidado abaixo:\n");
        texto.append(relato).append('\n');

        texto.append("\n3. SOLUÇÃO ACORDADA ENTRE AS PARTES\n");
        if (possuiTexto(proposta.getStatusProposta())) {
            texto.append("Situação da proposta: ")
                    .append(formatarStatusProposta(proposta.getStatusProposta()))
                    .append('\n');
        }

        LocalDateTime dataSolucao = proposta.getAtualizadoEm() != null
                ? proposta.getAtualizadoEm()
                : proposta.getCriadoEm();
        if (dataSolucao != null) {
            texto.append("Data de formalização da proposta: ")
                    .append(dataSolucao.format(FORMATO_DATA_HORA))
                    .append('\n');
        }

        texto.append("Compromisso acordado:\n");
        texto.append(solucao).append('\n');

        texto.append("\n4. DISPOSIÇÕES FINAIS E VALIDAÇÃO\n");
        texto.append("4.1. O presente instrumento formaliza a concordância das partes quanto à solução descrita na Seção 3.\n");
        texto.append("4.2. Para produzir efeitos de encerramento definitivo no sistema ODRCON, este documento deve ser assinado digitalmente em duas etapas sequenciais em ferramenta compatível (ex.: Assinador Gov.br ou certificado digital padrão ICP-Brasil/PAdES): primeiro pelo solicitante e, em seguida, pelo representante da empresa sobre o arquivo já assinado.\n");
        texto.append("4.3. Após a validação das duas assinaturas digitais no arquivo PDF final devolvido à plataforma, a manifestação será encerrada com status Resolvida.");

        return texto.toString();
    }

    private static String formatarTipo(String tipo) {
        if (!possuiTexto(tipo)) {
            return "Manifestação";
        }
        return switch (tipo.trim().toUpperCase(Locale.ROOT)) {
            case "RECLAMACAO" -> "Reclamação";
            case "DENUNCIA" -> "Denúncia";
            case "SUGESTAO" -> "Sugestão";
            case "ELOGIO" -> "Elogio";
            default -> tipo.trim();
        };
    }

    private static String formatarStatusProposta(String status) {
        return switch (status.trim().toUpperCase(Locale.ROOT)) {
            case "ACEITA" -> "Aceita pelas partes";
            case "CONCLUIDA" -> "Concluída";
            case "PENDENTE" -> "Pendente";
            case "AGUARDANDO_ACORDO" -> "Aguardando acordo";
            default -> status.trim();
        };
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
