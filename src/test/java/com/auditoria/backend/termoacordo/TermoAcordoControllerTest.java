package com.auditoria.backend.termoacordo;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class TermoAcordoControllerTest {

    private TermoAcordoService termoAcordoService;
    private MockMvc mockMvc;

    @BeforeEach
    void configurar() {
        termoAcordoService = mock(TermoAcordoService.class);
        TermoAcordoController controller = new TermoAcordoController(termoAcordoService);
        mockMvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    private TermoAcordoResponse respostaExemplo(StatusTermoAcordo status, int versao) {
        OffsetDateTime agora = OffsetDateTime.of(2026, 12, 2, 13, 0, 0, 0, ZoneOffset.UTC);
        return new TermoAcordoResponse(
                10,
                70,
                50,
                "123456789",
                true,
                null,
                versao,
                "Cláusula 1: regularização do pagamento.",
                status,
                agora,
                agora,
                status == StatusTermoAcordo.EMITIDO ? agora : null,
                status == StatusTermoAcordo.CANCELADO ? agora : null
        );
    }

    @Test
    void deveCriarRascunhoComStatus201() throws Exception {
        when(termoAcordoService.criarRascunho(any(CriarTermoAcordoRequest.class), any()))
                .thenReturn(respostaExemplo(StatusTermoAcordo.RASCUNHO, 1));

        String payload = """
                {
                  "idManifestacao": 50,
                  "idProposta": 70,
                  "conteudo": "Cláusula 1: regularização do pagamento."
                }
                """;

        mockMvc.perform(post("/api/termos-acordo")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.idTermo").value(10))
                .andExpect(jsonPath("$.versao").value(1))
                .andExpect(jsonPath("$.statusTermo").value("RASCUNHO"));
    }

    @Test
    void deveGerarRascunhoAutomaticoComStatus201ETraduzir422QuandoFaltarSolucao() throws Exception {
        when(termoAcordoService.gerarRascunhoAutomatico(eq(50), isNull(), any()))
                .thenReturn(respostaExemplo(StatusTermoAcordo.RASCUNHO, 1));
        when(termoAcordoService.gerarRascunhoAutomatico(eq(50), eq(70), any()))
                .thenReturn(respostaExemplo(StatusTermoAcordo.RASCUNHO, 2));
        when(termoAcordoService.gerarRascunhoAutomatico(eq(51), isNull(), any()))
                .thenThrow(new TermoAcordoException(
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        "A manifestação resolvida não possui proposta de solução aceita ou concluída vinculada para gerar o termo de acordo."
                ));

        mockMvc.perform(post("/api/termos-acordo/manifestacao/50/gerar"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.versao").value(1))
                .andExpect(jsonPath("$.statusTermo").value("RASCUNHO"));

        mockMvc.perform(post("/api/termos-acordo/manifestacao/50/gerar").param("idProposta", "70"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.versao").value(2));

        mockMvc.perform(post("/api/termos-acordo/manifestacao/51/gerar"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.erro").exists());
    }

    @Test
    void deveRetornar400ParaRequisicaoInvalidaOuJsonMalFormado() throws Exception {
        // Conteúdo em branco
        mockMvc.perform(post("/api/termos-acordo")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idManifestacao\":50,\"idProposta\":70,\"conteudo\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.erro").value("O conteúdo do termo de acordo é obrigatório."));

        // JSON malformado
        mockMvc.perform(post("/api/termos-acordo")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{invalido"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.erro").exists());

        verifyNoInteractions(termoAcordoService);
    }

    @Test
    void deveConsultarEListarTermos() throws Exception {
        when(termoAcordoService.consultarPorId(eq(10), any()))
                .thenReturn(respostaExemplo(StatusTermoAcordo.EMITIDO, 1));
        when(termoAcordoService.listarPorManifestacao(eq(50), isNull(), any()))
                .thenReturn(List.of(respostaExemplo(StatusTermoAcordo.EMITIDO, 1)));

        mockMvc.perform(get("/api/termos-acordo/10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idTermo").value(10))
                .andExpect(jsonPath("$.statusTermo").value("EMITIDO"));

        mockMvc.perform(get("/api/termos-acordo/manifestacao/50"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].idManifestacao").value(50));

        when(termoAcordoService.listarPorManifestacao(eq(50), eq(70), any()))
                .thenReturn(List.of(respostaExemplo(StatusTermoAcordo.EMITIDO, 1)));

        mockMvc.perform(get("/api/termos-acordo/manifestacao/50").param("idProposta", "70"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].idProposta").value(70));
    }

    @Test
    void deveAtualizarEmitirCancelarVersionarEExcluirTermos() throws Exception {
        when(termoAcordoService.atualizarRascunho(eq(10), any(), any()))
                .thenReturn(respostaExemplo(StatusTermoAcordo.RASCUNHO, 1));
        when(termoAcordoService.emitir(eq(10), any()))
                .thenReturn(respostaExemplo(StatusTermoAcordo.EMITIDO, 1));
        when(termoAcordoService.cancelar(eq(10), any()))
                .thenReturn(respostaExemplo(StatusTermoAcordo.CANCELADO, 1));
        when(termoAcordoService.criarNovaVersao(eq(10), any(), any()))
                .thenReturn(respostaExemplo(StatusTermoAcordo.RASCUNHO, 2));

        mockMvc.perform(put("/api/termos-acordo/10")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"conteudo\":\"Texto atualizado\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.statusTermo").value("RASCUNHO"));

        mockMvc.perform(patch("/api/termos-acordo/10/emitir"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.statusTermo").value("EMITIDO"));

        mockMvc.perform(patch("/api/termos-acordo/10/cancelar"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.statusTermo").value("CANCELADO"));

        mockMvc.perform(post("/api/termos-acordo/10/versoes")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"conteudo\":\"Nova versão\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.versao").value(2));

        mockMvc.perform(post("/api/termos-acordo/10/versoes"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.versao").value(2));

        mockMvc.perform(delete("/api/termos-acordo/10"))
                .andExpect(status().isNoContent());
    }

    @Test
    void deveTraduzirTermoAcordoExceptionEmRespostaJsonDeErro() throws Exception {
        when(termoAcordoService.atualizarRascunho(eq(10), any(), any()))
                .thenThrow(new TermoAcordoException(
                        HttpStatus.CONFLICT,
                        "O texto de um termo emitido não pode ser alterado. Crie uma nova versão."
                ));

        mockMvc.perform(put("/api/termos-acordo/10")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"conteudo\":\"Novo texto\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.erro")
                        .value("O texto de um termo emitido não pode ser alterado. Crie uma nova versão."));
    }
}
