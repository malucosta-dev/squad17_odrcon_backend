package com.auditoria.backend.termoacordo;

import com.auditoria.backend.manifestacao.Manifestacao;
import com.auditoria.backend.manifestacao.ManifestacaoRepository;
import com.auditoria.backend.manifestacao.ManifestacaoStatusService;
import com.auditoria.backend.solucao.Proposta_solucao;
import com.auditoria.backend.solucao.Proposta_solucaoRepository;
import com.auditoria.backend.solucao.SolucaoController;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Teste real de integração com PostgreSQL local isolado (odrcon_teste) e trigger
 * original trg_controlar_termo_acordo.
 *
 * Só executa quando RUN_LOCAL_PG_INTEGRATION_TEST=true (nunca roda contra Neon).
 */
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "RUN_LOCAL_PG_INTEGRATION_TEST", matches = "true")
class ManifestacaoStatusTransicaoPostgresIntegrationTest {

    @Autowired ManifestacaoRepository manifestacaoRepository;
    @Autowired Proposta_solucaoRepository propostaRepository;
    @Autowired TermoAcordoRepository termoAcordoRepository;
    @Autowired ManifestacaoStatusService manifestacaoStatusService;
    @Autowired SolucaoController solucaoController;

    private Manifestacao salvarManifestacao(String statusInicial, String dadosEstruturados) {
        String sufixo = UUID.randomUUID().toString().substring(0, 8);
        Manifestacao m = new Manifestacao(
                null, 1, 1, 20, 10,
                "RECLAMACAO", statusInicial, "MEDIA",
                "Relato original real " + sufixo,
                "Relato tratado real " + sufixo,
                dadosEstruturados, null, 0, null, null,
                null, null, "WEB", "PG-INT-" + sufixo,
                false, "CONCLUIDO", null
        );
        return manifestacaoRepository.saveAndFlush(m);
    }

    @Test
    void deveEmitirTermoNaTriggerAoMudarStatusPorOutroFluxoEImpedirDuplicacao() {
        Manifestacao m = salvarManifestacao("EM_ACORDO", "{\"desejaAcordo\":true}");
        Proposta_solucao p = propostaRepository.saveAndFlush(new Proposta_solucao(
                null, m, "Solução aceita com acordo via dadosEstruturados.", false, "ACEITA", null, null
        ));

        // Transição direta pelo serviço centralizado, SEM passar por SolucaoController.aceitarProposta()
        Manifestacao atualizada = manifestacaoStatusService.atualizarStatusPorId(
                m.getIdManifestacao(),
                ManifestacaoStatusService.STATUS_AGUARDANDO_ASSINATURA
        );

        assertEquals("AGUARDANDO_ASSINATURA", atualizada.getStatus());

        List<TermoAcordo> termos = termoAcordoRepository
                .findByIdManifestacaoAndIdPropostaOrderByVersaoDesc(m.getIdManifestacao(), p.getIdProposta());
        assertEquals(1, termos.size());
        TermoAcordo emitido = termos.get(0);
        assertEquals(StatusTermoAcordo.EMITIDO, emitido.getStatusTermo());
        assertNotNull(emitido.getCriadoEm(), "criado_em deve ser preenchido pelo PostgreSQL");
        assertNotNull(emitido.getAtualizadoEm(), "atualizado_em deve ser preenchido pela trigger");
        assertNotNull(emitido.getEmitidoEm(), "emitido_em deve ser preenchido pela trigger trg_controlar_termo_acordo");
        assertNull(emitido.getCanceladoEm());

        // Simula retorno de status e nova transição para AGUARDANDO_ASSINATURA -> não deve duplicar termo EMITIDO
        manifestacaoStatusService.atualizarStatusPorId(m.getIdManifestacao(), "EM_ACORDO");
        manifestacaoStatusService.atualizarStatusPorId(
                m.getIdManifestacao(),
                ManifestacaoStatusService.STATUS_AGUARDANDO_ASSINATURA
        );

        List<TermoAcordo> termosAposRepeticao = termoAcordoRepository
                .findByIdManifestacaoAndIdPropostaOrderByVersaoDesc(m.getIdManifestacao(), p.getIdProposta());
        assertEquals(1, termosAposRepeticao.size(), "Não deve duplicar termo já emitido.");
        assertEquals(emitido.getIdTermo(), termosAposRepeticao.get(0).getIdTermo());
    }

    @Test
    void deveFazerRollbackRealNoPostgresQuandoTransicaoParaAguardandoAssinaturaNaoTiverPropostaAceita() {
        Manifestacao m = salvarManifestacao("EM_ACORDO", "{\"desejaAcordo\":true}");

        TermoAcordoException ex = assertThrows(
                TermoAcordoException.class,
                () -> manifestacaoStatusService.atualizarStatusPorId(
                        m.getIdManifestacao(),
                        ManifestacaoStatusService.STATUS_AGUARDANDO_ASSINATURA
                )
        );
        assertEquals(HttpStatus.UNPROCESSABLE_CONTENT, ex.getStatus());

        // Confirma rollback real no PostgreSQL
        Manifestacao recarregada = manifestacaoRepository.findById(m.getIdManifestacao()).orElseThrow();
        assertEquals("EM_ACORDO", recarregada.getStatus(), "Manifestação não pode permanecer em AGUARDANDO_ASSINATURA após rollback.");
        assertTrue(
                termoAcordoRepository.findByIdManifestacaoOrderByIdPropostaAscVersaoDesc(m.getIdManifestacao()).isEmpty()
        );
    }

    @Test
    void devePreservarAceiteComESemAcordoViaSolucaoControllerNoPostgresReal() {
        Authentication authSolicitante = UsernamePasswordAuthenticationToken.authenticated(
                "1:20", null, List.of(new SimpleGrantedAuthority("ROLE_CLIENTE"))
        );

        // 1. Aceite com acordo -> AGUARDANDO_ASSINATURA + termo EMITIDO via serviço centralizado
        Manifestacao mComAcordo = salvarManifestacao("EM_ACORDO", null);
        Proposta_solucao pComAcordo = propostaRepository.saveAndFlush(new Proposta_solucao(
                null, mComAcordo, "Solução formal com acordo.", true, "PENDENTE", null, null
        ));

        var respComAcordo = solucaoController.aceitarProposta(pComAcordo.getIdProposta(), authSolicitante);
        assertEquals(HttpStatus.OK, respComAcordo.getStatusCode());

        assertEquals("AGUARDANDO_ASSINATURA",
                manifestacaoRepository.findById(mComAcordo.getIdManifestacao()).orElseThrow().getStatus());
        List<TermoAcordo> termosComAcordo = termoAcordoRepository
                .findByIdManifestacaoAndIdPropostaOrderByVersaoDesc(mComAcordo.getIdManifestacao(), pComAcordo.getIdProposta());
        assertEquals(1, termosComAcordo.size());
        assertEquals(StatusTermoAcordo.EMITIDO, termosComAcordo.get(0).getStatusTermo());
        assertNotNull(termosComAcordo.get(0).getEmitidoEm());

        // 2. Aceite sem acordo -> RESOLVIDA + 0 termos
        Manifestacao mSemAcordo = salvarManifestacao("EM_ACORDO", null);
        Proposta_solucao pSemAcordo = propostaRepository.saveAndFlush(new Proposta_solucao(
                null, mSemAcordo, "Solução direta sem acordo.", false, "PENDENTE", null, null
        ));

        var respSemAcordo = solucaoController.aceitarProposta(pSemAcordo.getIdProposta(), authSolicitante);
        assertEquals(HttpStatus.OK, respSemAcordo.getStatusCode());

        assertEquals("RESOLVIDA",
                manifestacaoRepository.findById(mSemAcordo.getIdManifestacao()).orElseThrow().getStatus());
        assertTrue(
                termoAcordoRepository.findByIdManifestacaoOrderByIdPropostaAscVersaoDesc(mSemAcordo.getIdManifestacao()).isEmpty()
        );
    }
}
