package com.auditoria.backend.termoacordo;

import com.auditoria.backend.auth.CsrfController;
import com.auditoria.backend.auth.SecurityConfig;
import com.auditoria.backend.auth.Usuario;
import com.auditoria.backend.auth.UsuarioRepository;
import com.auditoria.backend.manifestacao.Manifestacao;
import com.auditoria.backend.manifestacao.ManifestacaoRepository;
import com.auditoria.backend.solucao.Proposta_solucao;
import com.auditoria.backend.solucao.Proposta_solucaoRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringJUnitWebConfig(TermoAcordoSegurancaTest.Configuracao.class)
class TermoAcordoSegurancaTest {

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @Import({
            SecurityConfig.class,
            CsrfController.class,
            TermoAcordoController.class,
            TermoAcordoService.class
    })
    static class Configuracao {
        @Bean
        TermoAcordoRepository termoAcordoRepository() {
            return mock(TermoAcordoRepository.class);
        }

        @Bean
        ManifestacaoRepository manifestacaoRepository() {
            return mock(ManifestacaoRepository.class);
        }

        @Bean
        Proposta_solucaoRepository propostaRepository() {
            return mock(Proposta_solucaoRepository.class);
        }

        @Bean
        UsuarioRepository usuarioRepository() {
            return mock(UsuarioRepository.class);
        }
    }

    @Autowired WebApplicationContext contexto;
    @Autowired TermoAcordoRepository termoAcordoRepository;
    @Autowired ManifestacaoRepository manifestacaoRepository;
    @Autowired Proposta_solucaoRepository propostaRepository;
    @Autowired UsuarioRepository usuarioRepository;

    MockMvc mvc;

    @BeforeEach
    void configurar() {
        reset(termoAcordoRepository);
        reset(manifestacaoRepository);
        reset(propostaRepository);
        reset(usuarioRepository);
        mvc = MockMvcBuilders.webAppContextSetup(contexto).apply(springSecurity()).build();
    }

    private void registrarUsuarioAtivo(int idEmpresa, int idUsuario, String perfilBanco) {
        Usuario u = mock(Usuario.class);
        when(u.getIdUsuario()).thenReturn(idUsuario);
        when(u.getIdEmpresa()).thenReturn(idEmpresa);
        when(u.getAtivo()).thenReturn(true);
        when(u.getPerfilUsuario()).thenReturn(perfilBanco);
        when(usuarioRepository.findById(idUsuario)).thenReturn(Optional.of(u));
    }

    @Test
    void deveNegarVisitanteAnonimoNasRotasDeTermoAcordo() throws Exception {
        mvc.perform(get("/api/termos-acordo/1"))
                .andExpect(status().isUnauthorized());

        mvc.perform(post("/api/termos-acordo")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idManifestacao\":10,\"idProposta\":20,\"conteudo\":\"Texto\"}"))
                .andExpect(status().isUnauthorized());

        mvc.perform(post("/api/termos-acordo/manifestacao/10/gerar")
                        .with(csrf()))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(termoAcordoRepository);
    }

    @Test
    void deveNegarAutenticadoSemTokenCsrfEmOperacoesMutaveis() throws Exception {
        mvc.perform(post("/api/termos-acordo")
                        .with(user("1:10").roles("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idManifestacao\":10,\"idProposta\":20,\"conteudo\":\"Texto\"}"))
                .andExpect(status().isForbidden());

        mvc.perform(post("/api/termos-acordo/manifestacao/10/gerar")
                        .with(user("1:10").roles("ADMIN")))
                .andExpect(status().isForbidden());

        mvc.perform(put("/api/termos-acordo/1")
                        .with(user("1:10").roles("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"conteudo\":\"Texto alterado\"}"))
                .andExpect(status().isForbidden());

        mvc.perform(patch("/api/termos-acordo/1/emitir")
                        .with(user("1:10").roles("ADMIN")))
                .andExpect(status().isForbidden());

        mvc.perform(delete("/api/termos-acordo/1")
                        .with(user("1:10").roles("ADMIN")))
                .andExpect(status().isForbidden());

        verifyNoInteractions(termoAcordoRepository);
    }

    @Test
    void deveNegarPerfilClienteMesmoComCsrf() throws Exception {
        registrarUsuarioAtivo(1, 55, "CLIENTE");

        mvc.perform(post("/api/termos-acordo")
                        .with(user("1:55").roles("CLIENTE"))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idManifestacao\":10,\"idProposta\":20,\"conteudo\":\"Texto\"}"))
                .andExpect(status().isForbidden());

        mvc.perform(post("/api/termos-acordo/manifestacao/10/gerar")
                        .with(user("1:55").roles("CLIENTE"))
                        .with(csrf()))
                .andExpect(status().isForbidden());

        mvc.perform(patch("/api/termos-acordo/1/emitir")
                        .with(user("1:55").roles("CLIENTE"))
                        .with(csrf()))
                .andExpect(status().isForbidden());

        mvc.perform(patch("/api/termos-acordo/1/cancelar")
                        .with(user("1:55").roles("CLIENTE"))
                        .with(csrf()))
                .andExpect(status().isForbidden());

        verifyNoInteractions(termoAcordoRepository);
    }

    @Test
    void deveBloquearUsuarioComPerfilRebaixadoNoBancoMesmoComSessaoAdmin() throws Exception {
        registrarUsuarioAtivo(1, 10, "CLIENTE");

        mvc.perform(get("/api/termos-acordo/1")
                        .with(user("1:10").roles("ADMIN")))
                .andExpect(status().isForbidden());

        verifyNoInteractions(termoAcordoRepository);
    }

    @Test
    void devePermitirEquipeAutenticadaComCsrfEBloquearEmpresaDiferente() throws Exception {
        registrarUsuarioAtivo(1, 10, "RESPONSAVEL");

        Manifestacao manifestacaoEmpresa1 = new Manifestacao(
                50, 1, 1, null, null, "RECLAMACAO", "RESOLVIDA",
                null, "Relato original da empresa 1", "Relato tratado da empresa 1", null, null, 0, null, null,
                null, null, "WEB", "123456789", true, "PENDENTE", null
        );
        Proposta_solucao propostaEmpresa1 = new Proposta_solucao(
                70, manifestacaoEmpresa1, "Solução concluída pela equipe", false, "CONCLUIDA", null, null
        );

        Manifestacao manifestacaoEmpresa2 = new Manifestacao(
                60, 1, 2, null, null, "RECLAMACAO", "RESOLVIDA",
                null, "Relato empresa 2", null, null, null, 0, null, null,
                null, null, "WEB", "987654321", true, "PENDENTE", null
        );

        when(manifestacaoRepository.findById(50)).thenReturn(Optional.of(manifestacaoEmpresa1));
        when(manifestacaoRepository.findById(60)).thenReturn(Optional.of(manifestacaoEmpresa2));
        when(propostaRepository.findByManifestacao_IdManifestacao(50)).thenReturn(java.util.List.of(propostaEmpresa1));
        when(propostaRepository.findById(70)).thenReturn(Optional.of(propostaEmpresa1));
        when(termoAcordoRepository.travarPropostaParaVersionamento(70, 50)).thenReturn(Optional.of(70));
        when(termoAcordoRepository.findMaxVersaoByIdProposta(70)).thenReturn(0);

        OffsetDateTime agora = OffsetDateTime.now(ZoneOffset.UTC);
        when(termoAcordoRepository.saveAndFlush(any(TermoAcordo.class))).thenAnswer(inv -> {
            TermoAcordo t = inv.getArgument(0);
            return new TermoAcordo(
                    100, t.getIdProposta(), t.getIdManifestacao(), null,
                    t.getVersao(), t.getConteudo(), t.getStatusTermo(),
                    agora, agora, null, null
            );
        });

        // Empresa 1 cria rascunho para sua própria manifestação resolvida -> 201 Created
        mvc.perform(post("/api/termos-acordo")
                        .with(user("1:10").roles("RESPONSAVEL"))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idManifestacao\":50,\"idProposta\":70,\"conteudo\":\"Termo formal de acordo.\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.idTermo").value(100))
                .andExpect(jsonPath("$.statusTermo").value("RASCUNHO"));

        // Empresa 1 gera rascunho automático para sua manifestação resolvida -> 201 Created
        mvc.perform(post("/api/termos-acordo/manifestacao/50/gerar")
                        .with(user("1:10").roles("RESPONSAVEL"))
                        .with(csrf()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.statusTermo").value("RASCUNHO"));

        // Empresa 1 tentando listar ou gerar termo para manifestação da Empresa 2 -> 404 Not Found
        mvc.perform(get("/api/termos-acordo/manifestacao/60")
                        .with(user("1:10").roles("RESPONSAVEL")))
                .andExpect(status().isNotFound());

        mvc.perform(post("/api/termos-acordo/manifestacao/60/gerar")
                        .with(user("1:10").roles("RESPONSAVEL"))
                        .with(csrf()))
                .andExpect(status().isNotFound());
    }
}
