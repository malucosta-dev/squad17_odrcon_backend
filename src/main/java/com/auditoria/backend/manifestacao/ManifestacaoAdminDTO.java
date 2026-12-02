package com.auditoria.backend.manifestacao;

import java.time.LocalDateTime;

/**
 * DTO enriquecido para a listagem administrativa de reclamações.
 * Inclui flags extras úteis para a tela de gerenciamento (filtros de UI).
 */
public record ManifestacaoAdminDTO(
        Integer idManifestacao,
        String protocoloUnico,
        String tipo,
        String status,
        String descricaoOriginal,
        Boolean anonimo,
        LocalDateTime criadoEm,
        boolean temPropostaPendente,
        boolean temAnexo,
        Boolean desejaAcordo
) {
    public static ManifestacaoAdminDTO de(
            Manifestacao m,
            boolean temPropostaPendente,
            boolean temAnexo,
            Boolean desejaAcordo
    ) {
        return new ManifestacaoAdminDTO(
                m.getIdManifestacao(),
                m.getProtocoloUnico(),
                m.getTipo(),
                m.getStatus(),
                m.getDescricaoOriginal(),
                m.getAnonimo(),
                m.getCriadoEm(),
                temPropostaPendente,
                temAnexo,
                desejaAcordo
        );
    }
}
