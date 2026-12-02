package com.auditoria.backend.comprovante;

import com.auditoria.backend.auth.Usuario;
import com.auditoria.backend.manifestacao.Manifestacao;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

import java.time.LocalDateTime;

/** Dados ficticios e um gerenciador de transacao sem banco. */
final class ComprovanteFixtures {

    static Usuario usuario(int idUsuario, int idEmpresa) {
        Usuario u = new Usuario(idEmpresa, "João da Conceição (Teste)", "joao@exemplo.test", "hash");
        ReflectionTestUtils.setField(u, "idUsuario", idUsuario);
        return u;
    }

    static Manifestacao manifestacao(int id, Integer idSolicitante, int idEmpresa, String descricao, boolean anonimo) {
        return new Manifestacao(id, null, idEmpresa, idSolicitante, null, "RECLAMACAO", "RECEBIDO", null,
                descricao, null, null, null, 0, null, null, LocalDateTime.of(2026, 12, 2, 14, 30, 5), null,
                "WEB", "123456789", anonimo, "PENDENTE", null);
    }

    static class TransacaoFalsa extends AbstractPlatformTransactionManager {
        boolean falharNoCommit;

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            if (falharNoCommit) {
                throw new org.springframework.transaction.TransactionSystemException("commit falhou");
            }
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
        }

        @Override
        protected boolean shouldCommitOnGlobalRollbackOnly() {
            return false;
        }
    }
}
