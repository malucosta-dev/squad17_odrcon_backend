package com.auditoria.backend.avaliacao;

import com.auditoria.backend.auth.SecurityConfig;
import com.auditoria.backend.auth.Usuario;
import com.auditoria.backend.auth.UsuarioRepository;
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

import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringJUnitWebConfig(AvaliacaoControllerTest.Configuracao.class)
class AvaliacaoControllerTest {

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @Import({
            SecurityConfig.class,
            AvaliacaoController.class
    })
    static class Configuracao {
        @Bean
        AvaliacaoRepository avaliacaoRepository() {
            return mock(AvaliacaoRepository.class);
        }

        @Bean
        UsuarioRepository usuarioRepository() {
            return mock(UsuarioRepository.class);
        }
    }

    @Autowired
    WebApplicationContext contexto;
    @Autowired
    AvaliacaoRepository avaliacaoRepository;
    @Autowired
    UsuarioRepository usuarioRepository;

    MockMvc mvc;

    @BeforeEach
    void configurar() {
        reset(avaliacaoRepository);
        reset(usuarioRepository);
        mvc = MockMvcBuilders.webAppContextSetup(contexto)
                .apply(springSecurity())
                .build();
    }

    private Usuario mockUsuario(int idEmpresa, int idUsuario, boolean ativo) {
        Usuario usuario = mock(Usuario.class);
        when(usuario.getIdEmpresa()).thenReturn(idEmpresa);
        when(usuario.getIdUsuario()).thenReturn(idUsuario);
        when(usuario.getAtivo()).thenReturn(ativo);
        return usuario;
    }

    @Test
    void deveRegistrarAvaliacaoParaColaboradorAutenticadoSemExigirEmail() throws Exception {
        Usuario colaborador = mockUsuario(3, 15, true);
        when(usuarioRepository.findById(15)).thenReturn(Optional.of(colaborador));
        when(avaliacaoRepository.save(any(Who5Avaliacao.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        String payload = """
                {
                  "avaliacao": {
                    "respostas": {
                      "q1": 4,
                      "q2": 3,
                      "q3": 5,
                      "q4": 2,
                      "q5": 4
                    },
                    "preenchidaEm": "2026-12-06T21:30:00.000Z"
                  }
                }
                """;

        mvc.perform(post("/api/who5/avaliacoes")
                        .with(user("3:15").roles("COLABORADOR"))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.mensagem").value("Avaliacao registrada com sucesso."));

        verify(avaliacaoRepository).save(any(Who5Avaliacao.class));
    }

    @Test
    void deveRecusarQuandoNaoAutenticado() throws Exception {
        String payload = """
                {
                  "avaliacao": {
                    "respostas": { "q1": 4, "q2": 3, "q3": 5, "q4": 2, "q5": 4 }
                  }
                }
                """;

        mvc.perform(post("/api/who5/avaliacoes")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(avaliacaoRepository);
    }

    @Test
    void deveRecusarClienteCom403() throws Exception {
        String payload = """
                {
                  "avaliacao": {
                    "respostas": { "q1": 4, "q2": 3, "q3": 5, "q4": 2, "q5": 4 }
                  }
                }
                """;

        mvc.perform(post("/api/who5/avaliacoes")
                        .with(user("3:22").roles("CLIENTE"))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isForbidden());

        verifyNoInteractions(avaliacaoRepository);
    }

    @Test
    void deveRecusarUsuarioInativoOuDeOutraEmpresa() throws Exception {
        Usuario inativo = mockUsuario(3, 15, false);
        when(usuarioRepository.findById(15)).thenReturn(Optional.of(inativo));

        String payload = """
                {
                  "avaliacao": {
                    "respostas": { "q1": 4, "q2": 3, "q3": 5, "q4": 2, "q5": 4 }
                  }
                }
                """;

        mvc.perform(post("/api/who5/avaliacoes")
                        .with(user("3:15").roles("COLABORADOR"))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.erros[0]").value("Identificacao invalida."));

        verifyNoInteractions(avaliacaoRepository);
    }

    @Test
    void deveRetornar400QuandoRespostasIncompletasOuForaDaEscala() throws Exception {
        String payloadIncompleto = """
                {
                  "avaliacao": {
                    "respostas": { "q1": 4, "q2": 3, "q3": 5, "q4": 2 }
                  }
                }
                """;

        mvc.perform(post("/api/who5/avaliacoes")
                        .with(user("3:15").roles("COLABORADOR"))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payloadIncompleto))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.erros").isArray());

        String payloadForaEscala = """
                {
                  "avaliacao": {
                    "respostas": { "q1": 6, "q2": 3, "q3": 5, "q4": 2, "q5": 1 }
                  }
                }
                """;

        mvc.perform(post("/api/who5/avaliacoes")
                        .with(user("3:15").roles("COLABORADOR"))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payloadForaEscala))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.erros").isArray());

        verifyNoInteractions(avaliacaoRepository);
    }
}
