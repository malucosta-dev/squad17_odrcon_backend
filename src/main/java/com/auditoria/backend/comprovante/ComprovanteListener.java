package com.auditoria.backend.comprovante;

import com.auditoria.backend.manifestacao.ManifestacaoRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Gera o comprovante somente depois que a reclamacao esta gravada. Uma falha aqui
 * nao desfaz o registro: o PDF e gerado de novo no primeiro download.
 */
@Component
public class ComprovanteListener {

    private static final Logger LOG = LoggerFactory.getLogger(ComprovanteListener.class);

    private final ManifestacaoRepository manifestacaoRepository;
    private final ComprovanteService comprovanteService;

    public ComprovanteListener(ManifestacaoRepository manifestacaoRepository,
                               ComprovanteService comprovanteService) {
        this.manifestacaoRepository = manifestacaoRepository;
        this.comprovanteService = comprovanteService;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void aoRegistrar(ReclamacaoIdentificadaRegistrada evento) {
        try {
            manifestacaoRepository.findById(evento.idManifestacao())
                    .ifPresent(comprovanteService::original);
        } catch (RuntimeException e) {
            LOG.error("Falha ao gerar o comprovante da manifestacao {}", evento.idManifestacao(), e);
        }
    }
}
