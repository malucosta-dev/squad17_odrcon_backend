package com.auditoria.backend.comprovante;

import com.auditoria.backend.anexo.AnexoService;
import com.auditoria.backend.auth.UsuarioRepository;
import com.auditoria.backend.manifestacao.Manifestacao;
import com.auditoria.backend.manifestacao.ManifestacaoRepository;
import com.auditoria.backend.reclamacao.reclamacaoController.ReclamacaoController;
import com.auditoria.backend.reclamacao.reclamacaoService.DuplicidadeService;
import com.auditoria.backend.solucao.Proposta_solucaoRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Optional;

import static com.auditoria.backend.comprovante.ComprovanteFixtures.usuario;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(ReclamacaoController.class)
@AutoConfigureMockMvc(addFilters = false)
@RecordApplicationEvents
class RegistroDisparaComprovanteTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    ApplicationEvents eventos;

    @MockitoBean
    ManifestacaoRepository manifestacoes;
    @MockitoBean
    Proposta_solucaoRepository solucoes;
    @MockitoBean
    UsuarioRepository usuarios;
    @MockitoBean
    AnexoService anexos;
    @MockitoBean
    DuplicidadeService duplicidade;

    @BeforeEach
    void preparar() {
        when(usuarios.findById(10)).thenReturn(Optional.of(usuario(10, 3)));
        when(manifestacoes.save(any())).thenAnswer(chamada -> {
            Manifestacao m = chamada.getArgument(0);
            ReflectionTestUtils.setField(m, "idManifestacao", 42);
            return m;
        });
    }

    @Test
    void identificadaPublicaEventoEDevolveOId() throws Exception {
        mvc.perform(multipart("/api/reclamacao")
                        .param("isAnonimo", "false").param("reclamacao", "texto")
                        .param("hasSolucao", "false").param("hasAcordo", "false")
                        .principal(sessao("CLIENTE")))
                .andExpect(status().isCreated())
                .andExpect(header().string("X-Id-Manifestacao", "42"))
                .andExpect(header().exists("X-Protocolo"))
                .andExpect(content().string("Reclamacao criada com sucesso."));

        assertEquals(1, eventos.stream(ReclamacaoIdentificadaRegistrada.class).count());
    }

    @Test
    void equipeNaoRecebeComprovante() throws Exception {
        mvc.perform(multipart("/api/reclamacao")
                        .param("isAnonimo", "false").param("reclamacao", "texto")
                        .param("hasSolucao", "false").param("hasAcordo", "false")
                        .principal(sessao("ADMIN")))
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist("X-Id-Manifestacao"));

        assertEquals(0, eventos.stream(ReclamacaoIdentificadaRegistrada.class).count());
    }

    private static UsernamePasswordAuthenticationToken sessao(String perfil) {
        return UsernamePasswordAuthenticationToken.authenticated(
                "3:10", null, java.util.List.of(new SimpleGrantedAuthority("ROLE_" + perfil)));
    }

    @Test
    void anonimaNaoGeraComprovante() throws Exception {
        mvc.perform(multipart("/api/reclamacao")
                        .param("isAnonimo", "true").param("reclamacao", "texto").param("idEmpresa", "3")
                        .param("hasSolucao", "false").param("hasAcordo", "false"))
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist("X-Id-Manifestacao"));

        assertEquals(0, eventos.stream(ReclamacaoIdentificadaRegistrada.class).count());
    }
}
