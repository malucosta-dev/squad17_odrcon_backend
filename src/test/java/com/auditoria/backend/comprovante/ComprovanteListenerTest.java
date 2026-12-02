package com.auditoria.backend.comprovante;

import com.auditoria.backend.manifestacao.Manifestacao;
import com.auditoria.backend.manifestacao.ManifestacaoRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Optional;

import static com.auditoria.backend.comprovante.ComprovanteFixtures.*;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ComprovanteListenerTest {

    @EnableTransactionManagement
    static class Config {
    }

    private final ManifestacaoRepository manifestacoes = mock(ManifestacaoRepository.class);
    private final ComprovanteService servico = mock(ComprovanteService.class);
    private final Manifestacao manifestacao = manifestacao(7, 10, 3, "texto", false);
    private final AnnotationConfigApplicationContext contexto = new AnnotationConfigApplicationContext();
    private final TransactionTemplate transacao = new TransactionTemplate(new TransacaoFalsa());

    @BeforeEach
    void preparar() {
        when(manifestacoes.findById(7)).thenReturn(Optional.of(manifestacao));
        contexto.register(Config.class);
        contexto.registerBean(ComprovanteListener.class, () -> new ComprovanteListener(manifestacoes, servico));
        contexto.refresh();
    }

    @AfterEach
    void fechar() {
        contexto.close();
    }

    @Test
    void geraSomenteDepoisDoCommit() {
        transacao.executeWithoutResult(status -> {
            contexto.publishEvent(new ReclamacaoIdentificadaRegistrada(7));
            verifyNoInteractions(servico);
        });
        verify(servico).original(manifestacao);
    }

    @Test
    void rollbackNaoGeraComprovante() {
        transacao.executeWithoutResult(status -> {
            contexto.publishEvent(new ReclamacaoIdentificadaRegistrada(7));
            status.setRollbackOnly();
        });
        verifyNoInteractions(servico);
    }

    @Test
    void falhaNaGeracaoNaoDerrubaORegistro() {
        when(servico.original(any())).thenThrow(new IllegalStateException("disco cheio"));

        assertDoesNotThrow(() -> transacao.executeWithoutResult(
                status -> contexto.publishEvent(new ReclamacaoIdentificadaRegistrada(7))));
    }
}
