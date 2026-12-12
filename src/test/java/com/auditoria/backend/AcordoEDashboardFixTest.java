package com.auditoria.backend;

import com.auditoria.backend.anexo.Anexo;
import com.auditoria.backend.anexo.AnexoController;
import com.auditoria.backend.anexo.AnexoRepository;
import com.auditoria.backend.anexo.AnexoService;
import com.auditoria.backend.auth.Usuario;
import com.auditoria.backend.auth.UsuarioRepository;
import com.auditoria.backend.dashboard.DashboardRepository;
import com.auditoria.backend.dashboard.DashboardServiceDb;
import com.auditoria.backend.manifestacao.Manifestacao;
import com.auditoria.backend.manifestacao.ManifestacaoRepository;
import com.auditoria.backend.solucao.Proposta_solucao;
import com.auditoria.backend.solucao.Proposta_solucaoRepository;
import com.auditoria.backend.solucao.SolucaoController;
import com.auditoria.backend.solucao.solucaoDTO.CriarSolucaoDTO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AcordoEDashboardFixTest {

    @Test
    void manifestacaoIdentificaDesejaAcordoNosDadosEstruturados() {
        Manifestacao comAcordo = new Manifestacao();
        comAcordo.setDadosEstruturados("{\"desejaAcordo\": true}");
        assertTrue(comAcordo.desejaAcordoNosDados());

        Manifestacao semAcordo = new Manifestacao();
        assertFalse(semAcordo.desejaAcordoNosDados());
    }

    @Test
    void dashboardUsaStatusResolvidaPorPadrao() {
        DashboardRepository repo = mock(DashboardRepository.class);
        when(repo.total(eq(3), any(LocalDateTime.class))).thenReturn(4L);
        when(repo.totalPorStatus(eq(3), any(LocalDateTime.class), eq("RESOLVIDA"))).thenReturn(2L);
        when(repo.notaMedia(eq(3), any(LocalDate.class))).thenReturn(null);

        DashboardServiceDb service = new DashboardServiceDb(repo, "RESOLVIDA");
        var resumo = service.resumo(3, "todo");

        assertEquals(2L, resumo.get("reclamacoesResolvidas"));
        assertEquals(50L, resumo.get("percentualResolvidas"));
        verify(repo).totalPorStatus(eq(3), any(LocalDateTime.class), eq("RESOLVIDA"));
        verify(repo).notaMedia(eq(3), any(LocalDate.class));
    }

    @Test
    void solucaoControllerMantemEmAcordoQuandoManifestacaoDesejaAcordoSemPropostaPrevia() {
        Proposta_solucaoRepository solucaoRepo = mock(Proposta_solucaoRepository.class);
        ManifestacaoRepository manifestacaoRepo = mock(ManifestacaoRepository.class);
        UsuarioRepository usuarioRepo = mock(UsuarioRepository.class);

        Usuario admin = new Usuario(3, "Admin", "admin@empresa.com", "hash");
        when(usuarioRepo.findById(10)).thenReturn(Optional.of(admin));

        Manifestacao manifestacao = new Manifestacao(
                55, 1, 3, 20, null, "RECLAMACAO", "RECEBIDO", null,
                "Relato", null, "{\"desejaAcordo\":true}", null, 0,
                null, null, null, null, "WEB", "123456789", false, "PENDENTE", null
        );
        when(manifestacaoRepo.findById(55)).thenReturn(Optional.of(manifestacao));
        when(solucaoRepo.findByManifestacao_IdManifestacao(55)).thenReturn(List.of());
        when(solucaoRepo.save(any(Proposta_solucao.class))).thenAnswer(i -> i.getArgument(0));
        when(manifestacaoRepo.save(any(Manifestacao.class))).thenAnswer(i -> i.getArgument(0));

        SolucaoController controller = new SolucaoController(solucaoRepo, manifestacaoRepo, usuarioRepo);
        Authentication auth = UsernamePasswordAuthenticationToken.authenticated(
                "3:10", null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))
        );

        var resposta = controller.criarProposta(55, new CriarSolucaoDTO("Proposta da equipe", false), auth);

        assertEquals(HttpStatus.CREATED, resposta.getStatusCode());
        assertEquals("EM_ACORDO", manifestacao.getStatus());
    }

    @Test
    void aceitarPropostaDaEquipeEmManifestacaoComAcordoVaiParaAguardandoAssinaturaEExigeAutenticacao() {
        Proposta_solucaoRepository solucaoRepo = mock(Proposta_solucaoRepository.class);
        ManifestacaoRepository manifestacaoRepo = mock(ManifestacaoRepository.class);
        UsuarioRepository usuarioRepo = mock(UsuarioRepository.class);

        Usuario clienteDono = mock(Usuario.class);
        when(clienteDono.getIdUsuario()).thenReturn(20);
        when(clienteDono.getIdEmpresa()).thenReturn(3);
        when(clienteDono.getAtivo()).thenReturn(true);
        when(usuarioRepo.findById(20)).thenReturn(Optional.of(clienteDono));

        Usuario clienteOutraEmpresa = mock(Usuario.class);
        when(clienteOutraEmpresa.getIdUsuario()).thenReturn(99);
        when(clienteOutraEmpresa.getIdEmpresa()).thenReturn(9);
        when(clienteOutraEmpresa.getAtivo()).thenReturn(true);
        when(usuarioRepo.findById(99)).thenReturn(Optional.of(clienteOutraEmpresa));

        Manifestacao manifestacao = new Manifestacao(
                77, 1, 3, 20, null, "RECLAMACAO", "EM_ACORDO", null,
                "Relato sem solucao inicial", null, "{\"desejaAcordo\":true}", null, 0,
                null, null, null, null, "WEB", "111222333", false, "PENDENTE", null
        );
        Proposta_solucao propostaEquipe = new Proposta_solucao(
                500, manifestacao, "Teste solucao", false, "PENDENTE", null, null
        );
        propostaEquipe.registrarAutoria(10, "EQUIPE");

        when(solucaoRepo.findById(500)).thenReturn(Optional.of(propostaEquipe));
        when(solucaoRepo.findByManifestacao_IdManifestacao(77)).thenReturn(List.of(propostaEquipe));
        when(solucaoRepo.save(any(Proposta_solucao.class))).thenAnswer(i -> i.getArgument(0));
        when(manifestacaoRepo.save(any(Manifestacao.class))).thenAnswer(i -> i.getArgument(0));

        SolucaoController controller = new SolucaoController(solucaoRepo, manifestacaoRepo, usuarioRepo);

        assertEquals(HttpStatus.UNAUTHORIZED, controller.aceitarProposta(500, null).getStatusCode());

        Authentication authOutraEmpresa = UsernamePasswordAuthenticationToken.authenticated(
                "9:99", null, List.of(new SimpleGrantedAuthority("ROLE_CLIENTE"))
        );
        assertEquals(HttpStatus.NOT_FOUND, controller.aceitarProposta(500, authOutraEmpresa).getStatusCode());

        Authentication authDono = UsernamePasswordAuthenticationToken.authenticated(
                "3:20", null, List.of(new SimpleGrantedAuthority("ROLE_CLIENTE"))
        );
        var resposta = controller.aceitarProposta(500, authDono);

        assertEquals(HttpStatus.OK, resposta.getStatusCode());
        assertEquals("ACEITA", propostaEquipe.getStatusProposta());
        assertEquals("AGUARDANDO_ASSINATURA", manifestacao.getStatus());
    }

    @Test
    void anexoControllerPermiteSolicitanteENegaOutroCliente(@TempDir Path pasta) throws Exception {
        AnexoRepository anexoRepo = mock(AnexoRepository.class);
        AnexoService anexoService = new AnexoService(anexoRepo, pasta.toString(), 1024 * 1024);
        ManifestacaoRepository manifestacaoRepo = mock(ManifestacaoRepository.class);
        UsuarioRepository usuarioRepo = mock(UsuarioRepository.class);

        when(anexoRepo.save(any(Anexo.class))).thenAnswer(i -> i.getArgument(0));

        Manifestacao manifestacao = new Manifestacao(
                99, 1, 3, 20, null, "RECLAMACAO", "RECEBIDO", null,
                "Relato", null, null, null, 0,
                null, null, null, null, "WEB", "987654321", false, "PENDENTE", null
        );
        when(manifestacaoRepo.findById(99)).thenReturn(Optional.of(manifestacao));

        var arquivo = new MockMultipartFile("arquivo", "doc.pdf", "application/pdf", "%PDF".getBytes());
        Anexo salvo = anexoService.salvar(manifestacao, arquivo);
        when(anexoRepo.findByIdManifestacao(99)).thenReturn(List.of(salvo));

        Usuario dono = mock(Usuario.class);
        when(dono.getIdUsuario()).thenReturn(20);
        when(dono.getIdEmpresa()).thenReturn(3);
        when(dono.getAtivo()).thenReturn(true);
        when(usuarioRepo.findById(20)).thenReturn(Optional.of(dono));

        Usuario outro = mock(Usuario.class);
        when(outro.getIdUsuario()).thenReturn(21);
        when(outro.getIdEmpresa()).thenReturn(3);
        when(outro.getAtivo()).thenReturn(true);
        when(usuarioRepo.findById(21)).thenReturn(Optional.of(outro));

        AnexoController controller = new AnexoController(anexoRepo, anexoService, manifestacaoRepo, usuarioRepo);

        var authDono = UsernamePasswordAuthenticationToken.authenticated(
                "3:20", null, List.of(new SimpleGrantedAuthority("ROLE_CLIENTE"))
        );
        var respDono = controller.listarPorManifestacao(99, authDono);
        assertEquals(HttpStatus.OK, respDono.getStatusCode());
        assertEquals(1, respDono.getBody().size());
        assertEquals("DOCUMENTO", respDono.getBody().get(0).tipoAnexo());

        var authOutro = UsernamePasswordAuthenticationToken.authenticated(
                "3:21", null, List.of(new SimpleGrantedAuthority("ROLE_CLIENTE"))
        );
        var respOutro = controller.listarPorManifestacao(99, authOutro);
        assertEquals(HttpStatus.FORBIDDEN, respOutro.getStatusCode());

        assertThrows(ResponseStatusException.class,
                () -> anexoService.carregarArquivo(new Anexo(99, "DOCUMENTO", "../fora.pdf")));
    }
}
