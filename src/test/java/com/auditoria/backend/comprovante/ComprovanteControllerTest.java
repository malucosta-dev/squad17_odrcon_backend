package com.auditoria.backend.comprovante;

import com.auditoria.backend.auth.SecurityConfig;
import com.auditoria.backend.auth.UsuarioRepository;
import com.auditoria.backend.manifestacao.ManifestacaoRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.Optional;

import static com.auditoria.backend.comprovante.ComprovanteFixtures.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Controller e regras de seguranca reais (perfil dev, como no projeto); banco simulado. */
@WebMvcTest(ComprovanteController.class)
@Import({SecurityConfig.class, ComprovanteControllerTest.Seguranca.class})
@ActiveProfiles("dev")
class ComprovanteControllerTest {

    @TestConfiguration
    @EnableWebSecurity
    static class Seguranca {
    }

    @Autowired
    MockMvc mvc;

    @MockitoBean
    ManifestacaoRepository manifestacoes;

    @MockitoBean
    UsuarioRepository usuarios;

    @MockitoBean
    ComprovanteService servico;

    private final RequestPostProcessor dono = user("3:10").roles("CLIENTE");
    private final RequestPostProcessor outro = user("3:11").roles("CLIENTE");

    @BeforeEach
    void preparar() {
        when(usuarios.findById(10)).thenReturn(Optional.of(usuario(10, 3)));
        when(usuarios.findById(11)).thenReturn(Optional.of(usuario(11, 3)));
        when(manifestacoes.findById(7)).thenReturn(Optional.of(manifestacao(7, 10, 3, "texto", false)));
        when(manifestacoes.findById(8)).thenReturn(Optional.of(manifestacao(8, 10, 3, "texto", true)));
        when(servico.original(any())).thenReturn("%PDF-1.4".getBytes());
        when(servico.situacao(any())).thenReturn(new ComprovanteService.Situacao(true, false, null, 0, false));
    }

    @Test
    void donoBaixaConsultaEEnvia() throws Exception {
        mvc.perform(get("/api/reclamacao/7/comprovante/original").with(dono))
                .andExpect(status().isOk())
                .andExpect(content().contentType("application/pdf"))
                .andExpect(header().string("Content-Disposition",
                        "attachment; filename=\"comprovante-reclamacao-7.pdf\""));
        mvc.perform(get("/api/reclamacao/7/comprovante").with(dono))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.originalDisponivel").value(true))
                .andExpect(jsonPath("$.assinaturaValidada").value(false));
        mvc.perform(multipart("/api/reclamacao/7/comprovante/assinado")
                        .file(new MockMultipartFile("arquivo", "a.pdf", "application/pdf", "x".getBytes()))
                        .with(dono).with(csrf()))
                .andExpect(status().isCreated());
    }

    @Test
    void outroConsumidorNaoAcessaNada() throws Exception {
        mvc.perform(get("/api/reclamacao/7/comprovante").with(outro)).andExpect(status().isNotFound());
        mvc.perform(get("/api/reclamacao/7/comprovante/original").with(outro)).andExpect(status().isNotFound());
        mvc.perform(multipart("/api/reclamacao/7/comprovante/assinado")
                        .file(new MockMultipartFile("arquivo", "a.pdf", "application/pdf", "x".getBytes()))
                        .with(outro).with(csrf()))
                .andExpect(status().isNotFound());
        verifyNoInteractions(servico);
    }

    @Test
    void semSessaoOuPerfilDeEquipeSaoBarradosMesmoEmDev() throws Exception {
        mvc.perform(get("/api/reclamacao/7/comprovante/original")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/reclamacao/7/comprovante").with(user("3:10").roles("ADMIN")))
                .andExpect(status().isForbidden());
        verifyNoInteractions(servico);
    }

    @Test
    void reclamacaoAnonimaNaoTemComprovante() throws Exception {
        mvc.perform(get("/api/reclamacao/8/comprovante").with(dono)).andExpect(status().isNotFound());
    }
}
