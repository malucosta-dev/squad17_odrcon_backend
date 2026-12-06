package com.auditoria.backend.termoacordo;

import com.auditoria.backend.manifestacao.Manifestacao;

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
        OffsetDateTime canceladoEm
) {
    public static TermoAcordoResponse de(TermoAcordo termo, Manifestacao manifestacao) {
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
                termo.getCanceladoEm()
        );
    }
}
