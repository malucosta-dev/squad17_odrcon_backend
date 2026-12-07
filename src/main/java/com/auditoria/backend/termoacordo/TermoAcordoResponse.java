package com.auditoria.backend.termoacordo;

import com.auditoria.backend.manifestacao.Manifestacao;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.OffsetDateTime;

/**
 * Representação de saída de um Termo de Acordo.
 * Não expõe dados identificadores de denunciantes (ex.: idSolicitante),
 * preservando o anonimato das manifestações.
 */
public record TermoAcordoResponse(
        Integer idTermo,
        Integer idProposta,
        Integer idManifestacao,
        String protocoloManifestacao,
        Boolean manifestacaoAnonima,
        Integer idAnexoPdf,
        Integer versao,
        String conteudo,
        StatusTermoAcordo statusTermo,
        OffsetDateTime criadoEm,
        OffsetDateTime atualizadoEm,
        OffsetDateTime emitidoEm,
        OffsetDateTime canceladoEm,
        String etapaAssinatura,
        Integer idAnexoPdfUsuario,
        String assinanteUsuario,
        String assinadoUsuarioEm,
        String assinanteEquipe,
        String assinadoEquipeEm
) {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    public TermoAcordoResponse(
            Integer idTermo,
            Integer idProposta,
            Integer idManifestacao,
            String protocoloManifestacao,
            Boolean manifestacaoAnonima,
            Integer idAnexoPdf,
            Integer versao,
            String conteudo,
            StatusTermoAcordo statusTermo,
            OffsetDateTime criadoEm,
            OffsetDateTime atualizadoEm,
            OffsetDateTime emitidoEm,
            OffsetDateTime canceladoEm
    ) {
        this(
                idTermo, idProposta, idManifestacao, protocoloManifestacao, manifestacaoAnonima,
                idAnexoPdf, versao, conteudo, statusTermo, criadoEm, atualizadoEm, emitidoEm, canceladoEm,
                idAnexoPdf != null ? "CONCLUIDA" : "AGUARDANDO_SOLICITANTE",
                null, null, null, null, null
        );
    }

    public static TermoAcordoResponse de(TermoAcordo termo, Manifestacao manifestacao) {
        MetadadosAssinatura meta = extrairMetadados(manifestacao);
        String etapa;
        if (termo.getIdAnexoPdf() != null) {
            etapa = "CONCLUIDA";
        } else if (meta.idAnexoPdfUsuario() != null) {
            etapa = "AGUARDANDO_EQUIPE";
        } else {
            etapa = "AGUARDANDO_SOLICITANTE";
        }

        return new TermoAcordoResponse(
                termo.getIdTermo(),
                termo.getIdProposta(),
                termo.getIdManifestacao(),
                manifestacao != null ? manifestacao.getProtocoloUnico() : null,
                manifestacao != null ? Boolean.TRUE.equals(manifestacao.getAnonimo()) : null,
                termo.getIdAnexoPdf(),
                termo.getVersao(),
                termo.getConteudo(),
                termo.getStatusTermo(),
                termo.getCriadoEm(),
                termo.getAtualizadoEm(),
                termo.getEmitidoEm(),
                termo.getCanceladoEm(),
                etapa,
                meta.idAnexoPdfUsuario(),
                meta.assinanteUsuario(),
                meta.assinadoUsuarioEm(),
                meta.assinanteEquipe(),
                meta.assinadoEquipeEm()
        );
    }

    private static MetadadosAssinatura extrairMetadados(Manifestacao manifestacao) {
        if (manifestacao == null
                || manifestacao.getDadosEstruturados() == null
                || manifestacao.getDadosEstruturados().isBlank()) {
            return MetadadosAssinatura.VAZIO;
        }
        try {
            JsonNode node = JSON.readTree(manifestacao.getDadosEstruturados());
            Integer idAnexoUsuario = node.hasNonNull("idAnexoPdfUsuario")
                    && node.get("idAnexoPdfUsuario").canConvertToInt()
                    ? node.get("idAnexoPdfUsuario").asInt()
                    : null;
            return new MetadadosAssinatura(
                    idAnexoUsuario,
                    textoOuNull(node, "assinanteUsuario"),
                    textoOuNull(node, "assinadoUsuarioEm"),
                    textoOuNull(node, "assinanteEquipe"),
                    textoOuNull(node, "assinadoEquipeEm")
            );
        } catch (JacksonException ex) {
            return MetadadosAssinatura.VAZIO;
        }
    }

    private static String textoOuNull(JsonNode node, String campo) {
        return node.hasNonNull(campo) && node.get(campo).isString()
                ? node.get(campo).asString()
                : null;
    }

    private record MetadadosAssinatura(
            Integer idAnexoPdfUsuario,
            String assinanteUsuario,
            String assinadoUsuarioEm,
            String assinanteEquipe,
            String assinadoEquipeEm
    ) {
        static final MetadadosAssinatura VAZIO = new MetadadosAssinatura(null, null, null, null, null);
    }
}
