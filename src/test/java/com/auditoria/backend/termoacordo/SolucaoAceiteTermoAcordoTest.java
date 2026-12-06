package com.auditoria.backend.termoacordo;

import com.auditoria.backend.auth.Usuario;
import com.auditoria.backend.auth.UsuarioRepository;
import com.auditoria.backend.manifestacao.Manifestacao;
import com.auditoria.backend.manifestacao.ManifestacaoRepository;
import com.auditoria.backend.manifestacao.ManifestacaoStatusService;
import com.auditoria.backend.solucao.Proposta_solucao;
import com.auditoria.backend.solucao.Proposta_solucaoRepository;
import com.auditoria.backend.solucao.SolucaoController;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.orm.jpa.JpaSystemException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringJUnitConfig(SolucaoAceiteTermoAcordoTest.ConfiguracaoTransacional.class)
class SolucaoAceiteTermoAcordoTest {

    static class RecordingTransactionManager extends AbstractPlatformTransactionManager {

        private static final long serialVersionUID = 1L;

        private final transient ThreadLocal<TxState> txAtual = new ThreadLocal<>();

        final AtomicInteger begins = new AtomicInteger();
        final AtomicInteger commits = new AtomicInteger();
        final AtomicInteger rollbacks = new AtomicInteger();

        static class TxState {
            boolean ativa;
            boolean rollbackOnly;
        }

        void limparContadores() {
            txAtual.remove();
            begins.set(0);
            commits.set(0);
            rollbacks.set(0);
        }

        @Override
        protected Object doGetTransaction() {
            TxState estado = txAtual.get();
            if (estado == null) {
                estado = new TxState();
            }
            return estado;
        }

        @Override
        protected boolean isExistingTransaction(Object transaction) {
            return ((TxState) transaction).ativa;
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
            TxState estado = (TxState) transaction;
            estado.ativa = true;
            estado.rollbackOnly = false;
            txAtual.set(estado);
            begins.incrementAndGet();
        }

        @Override
        protected void doSetRollbackOnly(DefaultTransactionStatus status) {
            ((TxState) status.getTransaction()).rollbackOnly = true;
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            commits.incrementAndGet();
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
            rollbacks.incrementAndGet();
        }

        @Override
        protected void doCleanupAfterCompletion(Object transaction) {
            TxState estado = (TxState) transaction;
            estado.ativa = false;
            txAtual.remove();
        }
    }

    @Configuration
    @EnableTransactionManagement
    static class ConfiguracaoTransacional {

        @Bean
        RecordingTransactionManager transactionManager() {
            return new RecordingTransactionManager();
        }

        @Bean
        Proposta_solucaoRepository propostaRepository() {
            return mock(Proposta_solucaoRepository.class);
        }

        @Bean
        ManifestacaoRepository manifestacaoRepository() {
            return mock(ManifestacaoRepository.class);
        }

        @Bean
        UsuarioRepository usuarioRepository() {
            return mock(UsuarioRepository.class);
        }

        @Bean
        TermoAcordoRepository termoAcordoRepository() {
            return mock(TermoAcordoRepository.class);
        }

        @Bean
        TermoAcordoService termoAcordoService(
                TermoAcordoRepository termoAcordoRepository,
                ManifestacaoRepository manifestacaoRepository,
                Proposta_solucaoRepository propostaRepository,
                UsuarioRepository usuarioRepository
        ) {
            return new TermoAcordoService(
                    termoAcordoRepository,
                    manifestacaoRepository,
                    propostaRepository,
                    usuarioRepository
            );
        }

        @Bean
        ManifestacaoStatusService manifestacaoStatusService(
                ManifestacaoRepository manifestacaoRepository,
                TermoAcordoService termoAcordoService
        ) {
            return new ManifestacaoStatusService(manifestacaoRepository, termoAcordoService);
        }

        @Bean
        SolucaoController solucaoController(
                Proposta_solucaoRepository propostaRepository,
                ManifestacaoRepository manifestacaoRepository,
                UsuarioRepository usuarioRepository,
                ManifestacaoStatusService manifestacaoStatusService
        ) {
            return new SolucaoController(
                    propostaRepository,
                    manifestacaoRepository,
                    usuarioRepository,
                    manifestacaoStatusService
            );
        }

        @Bean
        TermoAcordoController termoAcordoController(TermoAcordoService termoAcordoService) {
            return new TermoAcordoController(termoAcordoService);
        }
    }

    @Autowired SolucaoController solucaoController;
    @Autowired TermoAcordoController termoAcordoController;
    @Autowired ManifestacaoStatusService manifestacaoStatusService;
    @Autowired TermoAcordoService termoAcordoService;
    @Autowired Proposta_solucaoRepository propostaRepository;
    @Autowired ManifestacaoRepository manifestacaoRepository;
    @Autowired UsuarioRepository usuarioRepository;
    @Autowired TermoAcordoRepository termoAcordoRepository;
    @Autowired RecordingTransactionManager transactionManager;

    private MockMvc mockMvc;

    @BeforeEach
    void configurar() {
        reset(propostaRepository);
        reset(manifestacaoRepository);
        reset(usuarioRepository);
        reset(termoAcordoRepository);
        transactionManager.limparContadores();
        mockMvc = MockMvcBuilders.standaloneSetup(solucaoController, termoAcordoController).build();
    }

    private Manifestacao criarManifestacao(
            int idManifestacao,
            int idEmpresa,
            Integer idSolicitante,
            String protocolo,
            String descricaoTratada
    ) {
        LocalDateTime criadoEm = LocalDateTime.of(2026, 12, 5, 9, 0);
        boolean anonima = idSolicitante == null;
        return new Manifestacao(
                idManifestacao, 1, idEmpresa, idSolicitante, 10,
                "RECLAMACAO", "EM_ACORDO", "MEDIA",
                "Relato original do solicitante.",
                descricaoTratada,
                null, null, 0, null, null,
                criadoEm, criadoEm, "WEB", protocolo, anonima, "CONCLUIDO", null
        );
    }

    private Authentication authUsuario(int idEmpresa, int idUsuario, String roleSessao, String perfilBanco, boolean ativo) {
        Usuario usuario = mock(Usuario.class);
        when(usuario.getIdUsuario()).thenReturn(idUsuario);
        when(usuario.getIdEmpresa()).thenReturn(idEmpresa);
        when(usuario.getAtivo()).thenReturn(ativo);
        when(usuario.getPerfilUsuario()).thenReturn(perfilBanco);
        when(usuarioRepository.findById(idUsuario)).thenReturn(Optional.of(usuario));

        return UsernamePasswordAuthenticationToken.authenticated(
                idEmpresa + ":" + idUsuario,
                null,
                List.of(new SimpleGrantedAuthority(roleSessao))
        );
    }

    private Authentication authEquipe(int idEmpresa, int idUsuario, String perfilBanco) {
        return authUsuario(idEmpresa, idUsuario, "ROLE_" + perfilBanco, perfilBanco, true);
    }

    @Test
    void deveGerarEEmitirTermoAutomaticamenteConsultarComoEmitidoEBloquearEdicao() throws Exception {
        Authentication auth = authEquipe(1, 10, "RESPONSAVEL");
        Manifestacao manifestacao = criarManifestacao(50, 1, null, "555666777", "Alteração unilateral de turno.");
        LocalDateTime dataProposta = LocalDateTime.of(2026, 12, 6, 11, 0);

        Proposta_solucao propostaAcordo = new Proposta_solucao(
                70, manifestacao,
                "Retorno ao turno matutino a partir da próxima semana.",
                true, "PENDENTE", dataProposta, dataProposta
        );
        Proposta_solucao outraProposta = new Proposta_solucao(
                71, manifestacao,
                "Proposta alternativa em aberto.",
                true, "PENDENTE", dataProposta, dataProposta
        );

        when(propostaRepository.findById(70)).thenReturn(Optional.of(propostaAcordo));
        when(propostaRepository.findByManifestacao_IdManifestacao(50))
                .thenReturn(List.of(propostaAcordo, outraProposta));
        when(manifestacaoRepository.findById(50)).thenReturn(Optional.of(manifestacao));
        when(termoAcordoRepository.travarPropostaParaVersionamento(70, 50)).thenReturn(Optional.of(70));
        when(termoAcordoRepository.findFirstByIdPropostaAndStatusTermoOrderByVersaoDesc(70, StatusTermoAcordo.EMITIDO))
                .thenReturn(Optional.empty());
        when(termoAcordoRepository.findFirstByIdPropostaOrderByVersaoDesc(70)).thenReturn(Optional.empty());
        when(termoAcordoRepository.findMaxVersaoByIdProposta(70)).thenReturn(0);

        OffsetDateTime agora = OffsetDateTime.now(ZoneOffset.UTC);
        List<StatusTermoAcordo> statusPersistidos = new ArrayList<>();
        final TermoAcordo[] ultimoSalvo = new TermoAcordo[1];

        when(termoAcordoRepository.saveAndFlush(any(TermoAcordo.class))).thenAnswer(inv -> {
            TermoAcordo t = inv.getArgument(0);
            statusPersistidos.add(t.getStatusTermo());
            TermoAcordo simuladoBanco = new TermoAcordo(
                    300,
                    t.getIdProposta(),
                    t.getIdManifestacao(),
                    null,
                    t.getVersao(),
                    t.getConteudo(),
                    t.getStatusTermo(),
                    agora,
                    agora,
                    t.getStatusTermo() == StatusTermoAcordo.EMITIDO ? agora : null,
                    null
            );
            ultimoSalvo[0] = simuladoBanco;
            return simuladoBanco;
        });

        ResponseEntity<String> resposta = solucaoController.aceitarProposta(70, auth);

        assertEquals(HttpStatus.OK, resposta.getStatusCode());
        assertEquals("Proposta aceita com sucesso.", resposta.getBody());
        assertEquals("ACEITA", propostaAcordo.getStatusProposta());
        assertEquals("RECUSADA", outraProposta.getStatusProposta());
        assertEquals("AGUARDANDO_ASSINATURA", manifestacao.getStatus());

        // Respeita a trigger PostgreSQL: 1º INSERT como RASCUNHO, 2º UPDATE para EMITIDO na mesma transação
        assertEquals(List.of(StatusTermoAcordo.RASCUNHO, StatusTermoAcordo.EMITIDO), statusPersistidos);
        assertNotNull(ultimoSalvo[0]);
        assertEquals(300, ultimoSalvo[0].getIdTermo());
        assertEquals(70, ultimoSalvo[0].getIdProposta());
        assertEquals(50, ultimoSalvo[0].getIdManifestacao());
        assertEquals(1, ultimoSalvo[0].getVersao());
        assertEquals(StatusTermoAcordo.EMITIDO, ultimoSalvo[0].getStatusTermo());
        assertNotNull(ultimoSalvo[0].getEmitidoEm());

        String texto = ultimoSalvo[0].getConteudo();
        assertTrue(texto.contains("Protocolo: 555666777"));
        assertTrue(texto.contains("Alteração unilateral de turno."));
        assertTrue(texto.contains("Retorno ao turno matutino a partir da próxima semana."));
        assertTrue(texto.contains("Status da proposta: ACEITA"));

        // Não declara resolução nem assinatura
        String maiusculo = texto.toUpperCase(Locale.ROOT);
        assertFalse(maiusculo.contains("RESOLVIDA"));
        assertFalse(maiusculo.contains("ASSINADO"));
        assertFalse(maiusculo.contains("ASSINATURA"));

        verify(termoAcordoRepository).travarPropostaParaVersionamento(70, 50);
        verify(termoAcordoRepository, times(2)).saveAndFlush(any(TermoAcordo.class));
        assertEquals(1, transactionManager.begins.get());
        assertEquals(1, transactionManager.commits.get());
        assertEquals(0, transactionManager.rollbacks.get());

        // Consulta do termo gerado retorna statusTermo: "EMITIDO"
        when(termoAcordoRepository.findById(300)).thenReturn(Optional.of(ultimoSalvo[0]));

        TermoAcordoResponse consultado = termoAcordoService.consultarPorId(300, auth);
        assertEquals(StatusTermoAcordo.EMITIDO, consultado.statusTermo());
        assertNotNull(consultado.emitidoEm());

        mockMvc.perform(get("/api/termos-acordo/300").principal(auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idTermo").value(300))
                .andExpect(jsonPath("$.statusTermo").value("EMITIDO"));

        // Termo emitido automaticamente não pode ser editado (409 Conflict)
        TermoAcordoException exEdicao = assertThrows(
                TermoAcordoException.class,
                () -> termoAcordoService.atualizarRascunho(
                        300,
                        new AtualizarTermoAcordoRequest("Tentativa de edição indevida"),
                        auth
                )
        );
        assertEquals(HttpStatus.CONFLICT, exEdicao.getStatus());
        assertEquals(texto, ultimoSalvo[0].getConteudo());
    }

    @Test
    void naoDeveGerarTermoAoAceitarPropostaSemAcordoDesejaAcordoFalse() {
        Authentication auth = authEquipe(1, 10, "RESPONSAVEL");
        Manifestacao manifestacao = criarManifestacao(50, 1, null, "555666778", "Dúvida sobre holerite.");
        Proposta_solucao propostaSemAcordo = new Proposta_solucao(
                72, manifestacao,
                "Esclarecimento enviado pela folha de pagamento.",
                false, "PENDENTE", null, null
        );

        when(propostaRepository.findById(72)).thenReturn(Optional.of(propostaSemAcordo));
        when(propostaRepository.findByManifestacao_IdManifestacao(50))
                .thenReturn(List.of(propostaSemAcordo));

        ResponseEntity<String> resposta = solucaoController.aceitarProposta(72, auth);

        assertEquals(HttpStatus.OK, resposta.getStatusCode());
        assertEquals("ACEITA", propostaSemAcordo.getStatusProposta());
        assertEquals("RESOLVIDA", manifestacao.getStatus());
        verifyNoInteractions(termoAcordoRepository);
        assertEquals(1, transactionManager.begins.get());
        assertEquals(1, transactionManager.commits.get());
        assertEquals(0, transactionManager.rollbacks.get());
    }

    @Test
    void devePreservarTermoEmitidoExistenteSemDuplicarEmChamadasRepetidasOuConcorrentes() {
        Authentication auth = authEquipe(1, 10, "RESPONSAVEL");
        Manifestacao manifestacao = criarManifestacao(50, 1, null, "555666779", "Ajuste de escala.");
        Proposta_solucao propostaAcordo = new Proposta_solucao(
                70, manifestacao,
                "Escala reorganizada com folga compensatória.",
                true, "PENDENTE", null, null
        );

        OffsetDateTime agora = OffsetDateTime.now(ZoneOffset.UTC);
        TermoAcordo termoEmitidoV1 = new TermoAcordo(
                301, 70, 50, null, 1, "Conteúdo emitido anteriormente",
                StatusTermoAcordo.EMITIDO, agora, agora, agora, null
        );

        when(propostaRepository.findById(70)).thenReturn(Optional.of(propostaAcordo));
        when(propostaRepository.findByManifestacao_IdManifestacao(50))
                .thenReturn(List.of(propostaAcordo));
        when(termoAcordoRepository.travarPropostaParaVersionamento(70, 50)).thenReturn(Optional.of(70));
        when(termoAcordoRepository.findFirstByIdPropostaAndStatusTermoOrderByVersaoDesc(70, StatusTermoAcordo.EMITIDO))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(termoEmitidoV1));
        when(termoAcordoRepository.findFirstByIdPropostaOrderByVersaoDesc(70)).thenReturn(Optional.empty());
        when(termoAcordoRepository.findMaxVersaoByIdProposta(70)).thenReturn(0);
        when(termoAcordoRepository.saveAndFlush(any(TermoAcordo.class))).thenAnswer(inv -> {
            TermoAcordo t = inv.getArgument(0);
            return new TermoAcordo(
                    301, t.getIdProposta(), t.getIdManifestacao(), null,
                    t.getVersao(), t.getConteudo(), t.getStatusTermo(),
                    agora, agora,
                    t.getStatusTermo() == StatusTermoAcordo.EMITIDO ? agora : null,
                    null
            );
        });

        // 1ª chamada: aceita e emite v1 (2 saveAndFlush: INSERT RASCUNHO + UPDATE EMITIDO)
        ResponseEntity<String> primeira = solucaoController.aceitarProposta(70, auth);
        assertEquals(HttpStatus.OK, primeira.getStatusCode());

        // 2ª chamada sequencial: proposta já finalizada -> 409 Conflict
        ResponseEntity<String> segunda = solucaoController.aceitarProposta(70, auth);
        assertEquals(HttpStatus.CONFLICT, segunda.getStatusCode());

        // Chamada concorrente após lock FOR UPDATE: encontra EMITIDO e preserva sem duplicar
        TermoAcordoResponse idempotente = termoAcordoService
                .garantirTermoEmitidoParaTransicaoAguardandoAssinatura(manifestacao, propostaAcordo);
        assertEquals(301, idempotente.idTermo());
        assertEquals(StatusTermoAcordo.EMITIDO, idempotente.statusTermo());
        verify(termoAcordoRepository, times(2)).saveAndFlush(any(TermoAcordo.class));
    }

    @Test
    void deveRetornarConflitoComRollbackQuandoExistirApenasRascunhoOuCanceladoSemModificarRetroativamente() {
        Authentication auth = authEquipe(1, 10, "RESPONSAVEL");
        OffsetDateTime agora = OffsetDateTime.now(ZoneOffset.UTC);

        // Cenário 1: existe apenas RASCUNHO -> 409 Conflict + rollback integral + rascunho preservado
        Manifestacao manifestacao1 = criarManifestacao(50, 1, null, "555666785", "Relato com rascunho prévio.");
        Proposta_solucao proposta1 = new Proposta_solucao(
                81, manifestacao1, "Solução 1.", true, "PENDENTE", null, null
        );
        TermoAcordo rascunhoExistente = new TermoAcordo(
                401, 81, 50, null, 1, "Rascunho manual preservado",
                StatusTermoAcordo.RASCUNHO, agora, agora, null, null
        );

        when(propostaRepository.findById(81)).thenReturn(Optional.of(proposta1));
        when(propostaRepository.findByManifestacao_IdManifestacao(50)).thenReturn(List.of(proposta1));
        when(termoAcordoRepository.travarPropostaParaVersionamento(81, 50)).thenReturn(Optional.of(81));
        when(termoAcordoRepository.findFirstByIdPropostaAndStatusTermoOrderByVersaoDesc(81, StatusTermoAcordo.EMITIDO))
                .thenReturn(Optional.empty());
        when(termoAcordoRepository.findFirstByIdPropostaOrderByVersaoDesc(81))
                .thenReturn(Optional.of(rascunhoExistente));

        TermoAcordoException exRascunho = assertThrows(
                TermoAcordoException.class,
                () -> solucaoController.aceitarProposta(81, auth)
        );
        assertEquals(HttpStatus.CONFLICT, exRascunho.getStatus());
        assertEquals(StatusTermoAcordo.RASCUNHO, rascunhoExistente.getStatusTermo());
        assertEquals("Rascunho manual preservado", rascunhoExistente.getConteudo());
        assertEquals(1, transactionManager.begins.get());
        assertEquals(0, transactionManager.commits.get());
        assertEquals(1, transactionManager.rollbacks.get());

        // Cenário 2: existe apenas CANCELADO -> 409 Conflict + rollback integral + cancelado preservado
        transactionManager.limparContadores();
        Manifestacao manifestacao2 = criarManifestacao(51, 1, null, "555666786", "Relato com termo cancelado.");
        Proposta_solucao proposta2 = new Proposta_solucao(
                82, manifestacao2, "Solução 2.", true, "PENDENTE", null, null
        );
        TermoAcordo canceladoExistente = new TermoAcordo(
                402, 82, 51, null, 1, "Termo cancelado preservado",
                StatusTermoAcordo.CANCELADO, agora, agora, null, agora
        );

        when(propostaRepository.findById(82)).thenReturn(Optional.of(proposta2));
        when(propostaRepository.findByManifestacao_IdManifestacao(51)).thenReturn(List.of(proposta2));
        when(termoAcordoRepository.travarPropostaParaVersionamento(82, 51)).thenReturn(Optional.of(82));
        when(termoAcordoRepository.findFirstByIdPropostaAndStatusTermoOrderByVersaoDesc(82, StatusTermoAcordo.EMITIDO))
                .thenReturn(Optional.empty());
        when(termoAcordoRepository.findFirstByIdPropostaOrderByVersaoDesc(82))
                .thenReturn(Optional.of(canceladoExistente));

        TermoAcordoException exCancelado = assertThrows(
                TermoAcordoException.class,
                () -> solucaoController.aceitarProposta(82, auth)
        );
        assertEquals(HttpStatus.CONFLICT, exCancelado.getStatus());
        assertEquals(StatusTermoAcordo.CANCELADO, canceladoExistente.getStatusTermo());
        assertEquals("Termo cancelado preservado", canceladoExistente.getConteudo());
        assertEquals(1, transactionManager.begins.get());
        assertEquals(0, transactionManager.commits.get());
        assertEquals(1, transactionManager.rollbacks.get());

        verify(termoAcordoRepository, never()).saveAndFlush(any());
    }

    @Test
    void deveFazerRollbackCompletoDaTransacaoQuandoEmissaoOuGeracaoAutomaticaFalhar() {
        Authentication auth = authEquipe(1, 10, "RESPONSAVEL");

        // Caso 1: descrição da proposta vazia -> 422 Unprocessable Content + rollback integral
        Manifestacao manifestacao1 = criarManifestacao(50, 1, null, "555666780", "Relato válido.");
        Proposta_solucao propostaSemTexto = new Proposta_solucao(
                73, manifestacao1, "   ", true, "PENDENTE", null, null
        );

        when(propostaRepository.findById(73)).thenReturn(Optional.of(propostaSemTexto));
        when(propostaRepository.findByManifestacao_IdManifestacao(50))
                .thenReturn(List.of(propostaSemTexto));
        when(termoAcordoRepository.travarPropostaParaVersionamento(73, 50)).thenReturn(Optional.of(73));
        when(termoAcordoRepository.findFirstByIdPropostaAndStatusTermoOrderByVersaoDesc(73, StatusTermoAcordo.EMITIDO))
                .thenReturn(Optional.empty());
        when(termoAcordoRepository.findFirstByIdPropostaOrderByVersaoDesc(73)).thenReturn(Optional.empty());

        TermoAcordoException exDados = assertThrows(
                TermoAcordoException.class,
                () -> solucaoController.aceitarProposta(73, auth)
        );
        assertEquals(HttpStatus.UNPROCESSABLE_CONTENT, exDados.getStatus());
        assertEquals(1, transactionManager.begins.get());
        assertEquals(0, transactionManager.commits.get());
        assertEquals(1, transactionManager.rollbacks.get());

        // Caso 2: INSERT do rascunho passa, mas UPDATE de emissão falha na trigger -> 409 + rollback integral
        transactionManager.limparContadores();
        Manifestacao manifestacao2 = criarManifestacao(51, 1, null, "555666781", "Outro relato válido.");
        Proposta_solucao propostaFalhaEmissao = new Proposta_solucao(
                74, manifestacao2, "Solução com acordo.", true, "PENDENTE", null, null
        );

        OffsetDateTime agora = OffsetDateTime.now(ZoneOffset.UTC);
        when(propostaRepository.findById(74)).thenReturn(Optional.of(propostaFalhaEmissao));
        when(propostaRepository.findByManifestacao_IdManifestacao(51))
                .thenReturn(List.of(propostaFalhaEmissao));
        when(termoAcordoRepository.travarPropostaParaVersionamento(74, 51)).thenReturn(Optional.of(74));
        when(termoAcordoRepository.findFirstByIdPropostaAndStatusTermoOrderByVersaoDesc(74, StatusTermoAcordo.EMITIDO))
                .thenReturn(Optional.empty());
        when(termoAcordoRepository.findFirstByIdPropostaOrderByVersaoDesc(74)).thenReturn(Optional.empty());
        when(termoAcordoRepository.findMaxVersaoByIdProposta(74)).thenReturn(0);
        when(termoAcordoRepository.saveAndFlush(any(TermoAcordo.class)))
                .thenAnswer(inv -> {
                    TermoAcordo t = inv.getArgument(0);
                    return new TermoAcordo(
                            305, t.getIdProposta(), t.getIdManifestacao(), null,
                            t.getVersao(), t.getConteudo(), StatusTermoAcordo.RASCUNHO,
                            agora, agora, null, null
                    );
                })
                .thenThrow(new JpaSystemException(new RuntimeException("Erro na trigger ao emitir termo")));

        TermoAcordoException exEmissao = assertThrows(
                TermoAcordoException.class,
                () -> solucaoController.aceitarProposta(74, auth)
        );
        assertEquals(HttpStatus.CONFLICT, exEmissao.getStatus());
        assertEquals(1, transactionManager.begins.get());
        assertEquals(0, transactionManager.commits.get());
        assertEquals(1, transactionManager.rollbacks.get());

        // Caso 3: falha de integridade já no INSERT -> 409 + rollback integral
        transactionManager.limparContadores();
        Manifestacao manifestacao3 = criarManifestacao(52, 1, null, "555666782", "Terceiro relato válido.");
        Proposta_solucao propostaFalhaInsert = new Proposta_solucao(
                76, manifestacao3, "Solução com acordo 3.", true, "PENDENTE", null, null
        );

        when(propostaRepository.findById(76)).thenReturn(Optional.of(propostaFalhaInsert));
        when(propostaRepository.findByManifestacao_IdManifestacao(52))
                .thenReturn(List.of(propostaFalhaInsert));
        when(termoAcordoRepository.travarPropostaParaVersionamento(76, 52)).thenReturn(Optional.of(76));
        when(termoAcordoRepository.findFirstByIdPropostaAndStatusTermoOrderByVersaoDesc(76, StatusTermoAcordo.EMITIDO))
                .thenReturn(Optional.empty());
        when(termoAcordoRepository.findFirstByIdPropostaOrderByVersaoDesc(76)).thenReturn(Optional.empty());
        when(termoAcordoRepository.findMaxVersaoByIdProposta(76)).thenReturn(0);
        when(termoAcordoRepository.saveAndFlush(any(TermoAcordo.class)))
                .thenThrow(new DataIntegrityViolationException("fk_termo_proposta_manifestacao"));

        TermoAcordoException exInsert = assertThrows(
                TermoAcordoException.class,
                () -> solucaoController.aceitarProposta(76, auth)
        );
        assertEquals(HttpStatus.CONFLICT, exInsert.getStatus());
        assertEquals(1, transactionManager.begins.get());
        assertEquals(0, transactionManager.commits.get());
        assertEquals(1, transactionManager.rollbacks.get());
    }

    @Test
    void deveValidarAutenticacaoAutorizacaoEIsolamentoPorEmpresaNoAceiteDaProposta() throws Exception {
        Manifestacao manifestacaoIdentificada = criarManifestacao(50, 1, 200, "555666790", "Relato identificado.");
        Manifestacao manifestacaoAnonima = criarManifestacao(51, 1, null, "555666791", "Relato anônimo.");
        Proposta_solucao propostaIdentificada = new Proposta_solucao(
                90, manifestacaoIdentificada, "Solução com acordo.", true, "PENDENTE", null, null
        );
        Proposta_solucao propostaAnonima = new Proposta_solucao(
                91, manifestacaoAnonima, "Solução para anônima.", true, "PENDENTE", null, null
        );

        when(propostaRepository.findById(90)).thenReturn(Optional.of(propostaIdentificada));
        when(propostaRepository.findById(91)).thenReturn(Optional.of(propostaAnonima));
        when(propostaRepository.findByManifestacao_IdManifestacao(50)).thenReturn(List.of(propostaIdentificada));

        // 1. Sem autenticação -> 401 Unauthorized
        mockMvc.perform(patch("/api/solucoes/90/aceitar"))
                .andExpect(status().isUnauthorized());

        // 2. Visitante anônimo (AnonymousAuthenticationToken) -> 401 Unauthorized
        Authentication anonimo = new AnonymousAuthenticationToken(
                "key", "anonymousUser", List.of(new SimpleGrantedAuthority("ROLE_ANONYMOUS"))
        );
        assertEquals(HttpStatus.UNAUTHORIZED, solucaoController.aceitarProposta(90, anonimo).getStatusCode());

        // 3. Usuário inativo -> 401 Unauthorized
        Authentication inativo = authUsuario(1, 15, "ROLE_ADMIN", "ADMIN", false);
        assertEquals(HttpStatus.UNAUTHORIZED, solucaoController.aceitarProposta(90, inativo).getStatusCode());

        // 4. Equipe de outra empresa (empresa 2 -> proposta empresa 1) -> 404 Not Found
        Authentication adminEmpresa2 = authEquipe(2, 30, "ADMIN");
        mockMvc.perform(patch("/api/solucoes/90/aceitar").principal(adminEmpresa2))
                .andExpect(status().isNotFound());

        // 5. Outro CLIENTE da mesma empresa (não é o solicitante 200) -> 403 Forbidden
        Authentication outroCliente = authUsuario(1, 201, "ROLE_CLIENTE", "CLIENTE", true);
        mockMvc.perform(patch("/api/solucoes/90/aceitar").principal(outroCliente))
                .andExpect(status().isForbidden());

        // 6. CLIENTE em reclamação anônima -> 403 Forbidden
        Authentication clienteQualquer = authUsuario(1, 200, "ROLE_CLIENTE", "CLIENTE", true);
        mockMvc.perform(patch("/api/solucoes/91/aceitar").principal(clienteQualquer))
                .andExpect(status().isForbidden());

        // 7. Sessão ROLE_ADMIN mas perfil rebaixado no banco para CLIENTE (não solicitante) -> 403 Forbidden
        Authentication sessaoRebaixada = authUsuario(1, 202, "ROLE_ADMIN", "CLIENTE", true);
        assertEquals(HttpStatus.FORBIDDEN, solucaoController.aceitarProposta(90, sessaoRebaixada).getStatusCode());

        // Nenhum bloqueio anterior alterou proposta ou gerou termo
        assertEquals("PENDENTE", propostaIdentificada.getStatusProposta());
        assertEquals("EM_ACORDO", manifestacaoIdentificada.getStatus());
        verifyNoInteractions(termoAcordoRepository);

        // 8. Solicitante autenticado da própria reclamação (empresa 1, idUsuario 200) -> 200 OK + termo EMITIDO
        OffsetDateTime agora = OffsetDateTime.now(ZoneOffset.UTC);
        when(termoAcordoRepository.travarPropostaParaVersionamento(90, 50)).thenReturn(Optional.of(90));
        when(termoAcordoRepository.findFirstByIdPropostaAndStatusTermoOrderByVersaoDesc(90, StatusTermoAcordo.EMITIDO))
                .thenReturn(Optional.empty());
        when(termoAcordoRepository.findFirstByIdPropostaOrderByVersaoDesc(90)).thenReturn(Optional.empty());
        when(termoAcordoRepository.findMaxVersaoByIdProposta(90)).thenReturn(0);
        when(termoAcordoRepository.saveAndFlush(any(TermoAcordo.class))).thenAnswer(inv -> {
            TermoAcordo t = inv.getArgument(0);
            return new TermoAcordo(
                    350, t.getIdProposta(), t.getIdManifestacao(), null,
                    t.getVersao(), t.getConteudo(), t.getStatusTermo(),
                    agora, agora,
                    t.getStatusTermo() == StatusTermoAcordo.EMITIDO ? agora : null,
                    null
            );
        });

        mockMvc.perform(patch("/api/solucoes/90/aceitar").principal(clienteQualquer))
                .andExpect(status().isOk())
                .andExpect(content().string("Proposta aceita com sucesso."));

        assertEquals("ACEITA", propostaIdentificada.getStatusProposta());
        assertEquals("AGUARDANDO_ASSINATURA", manifestacaoIdentificada.getStatus());
        verify(termoAcordoRepository, times(2)).saveAndFlush(any(TermoAcordo.class));
    }

    @Test
    void deveRetornarHttp422NoEndpointQuandoGeracaoAutomaticaFalharAposRollback() throws Exception {
        Authentication auth = authEquipe(1, 10, "RESPONSAVEL");
        Manifestacao manifestacao = criarManifestacao(52, 1, null, "   ", "Relato sem protocolo.");
        Proposta_solucao proposta = new Proposta_solucao(
                75, manifestacao, "Solução válida.", true, "PENDENTE", null, null
        );

        when(propostaRepository.findById(75)).thenReturn(Optional.of(proposta));
        when(propostaRepository.findByManifestacao_IdManifestacao(52)).thenReturn(List.of(proposta));
        when(termoAcordoRepository.travarPropostaParaVersionamento(75, 52)).thenReturn(Optional.of(75));
        when(termoAcordoRepository.findFirstByIdPropostaAndStatusTermoOrderByVersaoDesc(75, StatusTermoAcordo.EMITIDO))
                .thenReturn(Optional.empty());
        when(termoAcordoRepository.findFirstByIdPropostaOrderByVersaoDesc(75)).thenReturn(Optional.empty());

        mockMvc.perform(patch("/api/solucoes/75/aceitar").principal(auth))
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().string("A manifestação não possui protocolo registrado para gerar o termo de acordo."));

        assertEquals(1, transactionManager.begins.get());
        assertEquals(0, transactionManager.commits.get());
        assertEquals(1, transactionManager.rollbacks.get());
    }

    @Test
    void deveEmitirTermoAutomaticamenteQuandoManifestacaoDesejaAcordoNosDadosEstruturados() {
        Authentication auth = authUsuario(1, 200, "ROLE_CLIENTE", "CLIENTE", true);
        Manifestacao manifestacao = criarManifestacao(55, 1, 200, "555666799", "Relato sem proposta inicial.");
        manifestacao.setDadosEstruturados("{\"desejaAcordo\":true}");

        Proposta_solucao propostaEquipe = new Proposta_solucao(
                95, manifestacao, "Solução proposta pela equipe.", false, "PENDENTE", null, null
        );

        when(propostaRepository.findById(95)).thenReturn(Optional.of(propostaEquipe));
        when(propostaRepository.findByManifestacao_IdManifestacao(55)).thenReturn(List.of(propostaEquipe));
        when(termoAcordoRepository.travarPropostaParaVersionamento(95, 55)).thenReturn(Optional.of(95));
        when(termoAcordoRepository.findFirstByIdPropostaAndStatusTermoOrderByVersaoDesc(95, StatusTermoAcordo.EMITIDO))
                .thenReturn(Optional.empty());
        when(termoAcordoRepository.findFirstByIdPropostaOrderByVersaoDesc(95)).thenReturn(Optional.empty());
        when(termoAcordoRepository.findMaxVersaoByIdProposta(95)).thenReturn(0);

        OffsetDateTime agora = OffsetDateTime.now(ZoneOffset.UTC);
        List<StatusTermoAcordo> statusPersistidos = new ArrayList<>();
        when(termoAcordoRepository.saveAndFlush(any(TermoAcordo.class))).thenAnswer(inv -> {
            TermoAcordo t = inv.getArgument(0);
            statusPersistidos.add(t.getStatusTermo());
            return new TermoAcordo(
                    399, t.getIdProposta(), t.getIdManifestacao(), null,
                    t.getVersao(), t.getConteudo(), t.getStatusTermo(),
                    agora, agora,
                    t.getStatusTermo() == StatusTermoAcordo.EMITIDO ? agora : null,
                    null
            );
        });

        ResponseEntity<String> resposta = solucaoController.aceitarProposta(95, auth);

        assertEquals(HttpStatus.OK, resposta.getStatusCode());
        assertEquals("AGUARDANDO_ASSINATURA", manifestacao.getStatus());
        assertEquals(List.of(StatusTermoAcordo.RASCUNHO, StatusTermoAcordo.EMITIDO), statusPersistidos);
        assertEquals(1, transactionManager.begins.get());
        assertEquals(1, transactionManager.commits.get());
        assertEquals(0, transactionManager.rollbacks.get());
    }

    @Test
    void deveEmitirTermoAutomaticamenteQuandoStatusMudaParaAguardandoAssinaturaPorOutroFluxoDoBackend() {
        Manifestacao manifestacao = criarManifestacao(61, 1, 200, "666777888", "Relato migrado por outro fluxo.");
        manifestacao.setDadosEstruturados("{\"desejaAcordo\":true}");

        Proposta_solucao propostaAceita = new Proposta_solucao(
                96, manifestacao, "Solução aceita previamente.", false, "ACEITA", null, null
        );

        when(manifestacaoRepository.findById(61)).thenReturn(Optional.of(manifestacao));
        when(manifestacaoRepository.save(any(Manifestacao.class))).thenAnswer(i -> i.getArgument(0));
        when(propostaRepository.findByManifestacao_IdManifestacao(61)).thenReturn(List.of(propostaAceita));
        when(termoAcordoRepository.travarPropostaParaVersionamento(96, 61)).thenReturn(Optional.of(96));
        when(termoAcordoRepository.findFirstByIdPropostaAndStatusTermoOrderByVersaoDesc(96, StatusTermoAcordo.EMITIDO))
                .thenReturn(Optional.empty());
        when(termoAcordoRepository.findFirstByIdPropostaOrderByVersaoDesc(96)).thenReturn(Optional.empty());
        when(termoAcordoRepository.findMaxVersaoByIdProposta(96)).thenReturn(0);

        OffsetDateTime agora = OffsetDateTime.now(ZoneOffset.UTC);
        List<StatusTermoAcordo> statusPersistidos = new ArrayList<>();
        when(termoAcordoRepository.saveAndFlush(any(TermoAcordo.class))).thenAnswer(inv -> {
            TermoAcordo t = inv.getArgument(0);
            statusPersistidos.add(t.getStatusTermo());
            return new TermoAcordo(
                    410, t.getIdProposta(), t.getIdManifestacao(), null,
                    t.getVersao(), t.getConteudo(), t.getStatusTermo(),
                    agora, agora,
                    t.getStatusTermo() == StatusTermoAcordo.EMITIDO ? agora : null,
                    null
            );
        });

        // Acionado diretamente pelo serviço centralizado, SEM passar por SolucaoController.aceitarProposta()
        Manifestacao atualizada = manifestacaoStatusService.atualizarStatusPorId(61, "AGUARDANDO_ASSINATURA");

        assertEquals("AGUARDANDO_ASSINATURA", atualizada.getStatus());
        assertEquals(List.of(StatusTermoAcordo.RASCUNHO, StatusTermoAcordo.EMITIDO), statusPersistidos);
        assertEquals(1, transactionManager.begins.get());
        assertEquals(1, transactionManager.commits.get());
        assertEquals(0, transactionManager.rollbacks.get());

        // Reentrada quando já está em AGUARDANDO_ASSINATURA não duplica termo
        manifestacaoStatusService.atualizarStatus(atualizada, "AGUARDANDO_ASSINATURA");
        verify(termoAcordoRepository, times(2)).saveAndFlush(any(TermoAcordo.class));
    }

    @Test
    void deveRejeitarTransicaoParaAguardandoAssinaturaSemPropostaEfetivaComRollbackCompleto() {
        Manifestacao semPropostas = criarManifestacao(62, 1, 200, "666777889", "Relato sem proposta aceita.");
        Manifestacao apenasPendente = criarManifestacao(63, 1, 200, "666777890", "Relato com proposta pendente.");
        Proposta_solucao pendente = new Proposta_solucao(
                97, apenasPendente, "Ainda pendente.", true, "PENDENTE", null, null
        );

        when(manifestacaoRepository.save(any(Manifestacao.class))).thenAnswer(i -> i.getArgument(0));
        when(propostaRepository.findByManifestacao_IdManifestacao(62)).thenReturn(List.of());
        when(propostaRepository.findByManifestacao_IdManifestacao(63)).thenReturn(List.of(pendente));

        // Caso 1: nenhuma proposta vinculada -> 422 + rollback integral
        TermoAcordoException ex1 = assertThrows(
                TermoAcordoException.class,
                () -> manifestacaoStatusService.atualizarStatus(semPropostas, "AGUARDANDO_ASSINATURA")
        );
        assertEquals(HttpStatus.UNPROCESSABLE_CONTENT, ex1.getStatus());
        assertEquals(1, transactionManager.begins.get());
        assertEquals(0, transactionManager.commits.get());
        assertEquals(1, transactionManager.rollbacks.get());

        // Caso 2: apenas proposta PENDENTE (não ACEITA) -> 422 + rollback integral
        transactionManager.limparContadores();
        TermoAcordoException ex2 = assertThrows(
                TermoAcordoException.class,
                () -> manifestacaoStatusService.atualizarStatus(apenasPendente, "AGUARDANDO_ASSINATURA")
        );
        assertEquals(HttpStatus.UNPROCESSABLE_CONTENT, ex2.getStatus());
        assertEquals(1, transactionManager.begins.get());
        assertEquals(0, transactionManager.commits.get());
        assertEquals(1, transactionManager.rollbacks.get());

        verify(termoAcordoRepository, never()).saveAndFlush(any());
    }

    @Test
    void devePreservarTermoEmitidoExistenteSemDuplicarNaTransicaoViaManifestacaoStatusService() {
        Manifestacao manifestacao = criarManifestacao(64, 1, 200, "666777891", "Relato com termo já emitido.");
        Proposta_solucao propostaAceita = new Proposta_solucao(
                98, manifestacao, "Solução aceita.", true, "ACEITA", null, null
        );
        OffsetDateTime agora = OffsetDateTime.now(ZoneOffset.UTC);
        TermoAcordo jaEmitido = new TermoAcordo(
                420, 98, 64, null, 1, "Termo já emitido anteriormente",
                StatusTermoAcordo.EMITIDO, agora, agora, agora, null
        );

        when(manifestacaoRepository.save(any(Manifestacao.class))).thenAnswer(i -> i.getArgument(0));
        when(propostaRepository.findByManifestacao_IdManifestacao(64)).thenReturn(List.of(propostaAceita));
        when(termoAcordoRepository.travarPropostaParaVersionamento(98, 64)).thenReturn(Optional.of(98));
        when(termoAcordoRepository.findFirstByIdPropostaAndStatusTermoOrderByVersaoDesc(98, StatusTermoAcordo.EMITIDO))
                .thenReturn(Optional.of(jaEmitido));

        Manifestacao resultado = manifestacaoStatusService.atualizarStatus(manifestacao, "AGUARDANDO_ASSINATURA");

        assertEquals("AGUARDANDO_ASSINATURA", resultado.getStatus());
        verify(termoAcordoRepository, never()).saveAndFlush(any());
        assertEquals(1, transactionManager.begins.get());
        assertEquals(1, transactionManager.commits.get());
        assertEquals(0, transactionManager.rollbacks.get());
    }
}
