package com.auditoria.backend.termoacordo;

import com.auditoria.backend.auth.Usuario;
import com.auditoria.backend.auth.UsuarioRepository;
import com.auditoria.backend.manifestacao.Manifestacao;
import com.auditoria.backend.manifestacao.ManifestacaoRepository;
import com.auditoria.backend.solucao.Proposta_solucao;
import com.auditoria.backend.solucao.Proposta_solucaoRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.orm.jpa.JpaSystemException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class TermoAcordoServiceTest {

    private TermoAcordoRepository termoAcordoRepository;
    private ManifestacaoRepository manifestacaoRepository;
    private Proposta_solucaoRepository propostaRepository;
    private UsuarioRepository usuarioRepository;
    private TermoAcordoService service;

    @BeforeEach
    void configurar() {
        termoAcordoRepository = mock(TermoAcordoRepository.class);
        manifestacaoRepository = mock(ManifestacaoRepository.class);
        propostaRepository = mock(Proposta_solucaoRepository.class);
        usuarioRepository = mock(UsuarioRepository.class);

        service = new TermoAcordoService(
                termoAcordoRepository,
                manifestacaoRepository,
                propostaRepository,
                usuarioRepository
        );
    }

    private Authentication authEquipe(int idEmpresa, int idUsuario, String role) {
        String perfilBanco = role.startsWith("ROLE_") ? role.substring(5) : role;
        Usuario usuario = mock(Usuario.class);
        when(usuario.getIdUsuario()).thenReturn(idUsuario);
        when(usuario.getIdEmpresa()).thenReturn(idEmpresa);
        when(usuario.getAtivo()).thenReturn(true);
        when(usuario.getPerfilUsuario()).thenReturn(perfilBanco);
        when(usuarioRepository.findById(idUsuario)).thenReturn(Optional.of(usuario));

        return UsernamePasswordAuthenticationToken.authenticated(
                idEmpresa + ":" + idUsuario,
                null,
                List.of(new SimpleGrantedAuthority(role))
        );
    }

    private Manifestacao criarManifestacao(int idManifestacao, int idEmpresa, boolean anonima, String status) {
        return new Manifestacao(
                idManifestacao,
                1,
                idEmpresa,
                anonima ? null : 99,
                null,
                "RECLAMACAO",
                status,
                null,
                "Descrição original",
                "Descrição tratada",
                null,
                null,
                0,
                null,
                null,
                null,
                null,
                "WEB",
                "123456789",
                anonima,
                "PENDENTE",
                null
        );
    }

    private Proposta_solucao criarProposta(int idProposta, Manifestacao manifestacao, String statusProposta) {
        return criarProposta(idProposta, manifestacao, true, statusProposta);
    }

    private Proposta_solucao criarProposta(
            int idProposta,
            Manifestacao manifestacao,
            Boolean desejaAcordo,
            String statusProposta
    ) {
        return new Proposta_solucao(
                idProposta,
                manifestacao,
                "Proposta de ajuste de escala",
                desejaAcordo,
                statusProposta,
                null,
                null
        );
    }

    @Test
    void deveCriarRascunhoComVersaoInicialETravarProposta() {
        Authentication auth = authEquipe(1, 10, "ROLE_RESPONSAVEL");
        Manifestacao manifestacao = criarManifestacao(50, 1, true, "RESOLVIDA");
        Proposta_solucao proposta = criarProposta(70, manifestacao, false, "CONCLUIDA");

        when(manifestacaoRepository.findById(50)).thenReturn(Optional.of(manifestacao));
        when(propostaRepository.findById(70)).thenReturn(Optional.of(proposta));
        when(termoAcordoRepository.travarPropostaParaVersionamento(70, 50)).thenReturn(Optional.of(70));
        when(termoAcordoRepository.findMaxVersaoByIdProposta(70)).thenReturn(0);

        OffsetDateTime agora = OffsetDateTime.now(ZoneOffset.UTC);
        when(termoAcordoRepository.saveAndFlush(any(TermoAcordo.class))).thenAnswer(inv -> {
            TermoAcordo t = inv.getArgument(0);
            return new TermoAcordo(
                    100,
                    t.getIdProposta(),
                    t.getIdManifestacao(),
                    null,
                    t.getVersao(),
                    t.getConteudo(),
                    t.getStatusTermo(),
                    agora,
                    agora,
                    null,
                    null
            );
        });

        TermoAcordoResponse resposta = service.criarRascunho(
                new CriarTermoAcordoRequest(50, 70, "  Cláusula 1: ajuste em 5 dias úteis.  "),
                auth
        );

        assertEquals(100, resposta.idTermo());
        assertEquals(70, resposta.idProposta());
        assertEquals(50, resposta.idManifestacao());
        assertEquals("123456789", resposta.protocoloManifestacao());
        assertTrue(resposta.manifestacaoAnonima());
        assertEquals(1, resposta.versao());
        assertEquals(StatusTermoAcordo.RASCUNHO, resposta.statusTermo());
        assertEquals("Cláusula 1: ajuste em 5 dias úteis.", resposta.conteudo());
        assertNull(resposta.emitidoEm());
        assertNull(resposta.canceladoEm());
        verify(termoAcordoRepository).travarPropostaParaVersionamento(70, 50);
    }

    @Test
    void deveRejeitarPropostaInexistenteOuIncompativelComManifestacao() {
        Authentication auth = authEquipe(1, 10, "ROLE_ADMIN");
        Manifestacao manifestacaoA = criarManifestacao(50, 1, false, "EM_ACORDO");
        Manifestacao manifestacaoB = criarManifestacao(51, 1, false, "EM_ACORDO");
        Proposta_solucao propostaDeB = criarProposta(80, manifestacaoB, "ACEITA");

        when(manifestacaoRepository.findById(50)).thenReturn(Optional.of(manifestacaoA));
        when(propostaRepository.findById(999)).thenReturn(Optional.empty());
        when(propostaRepository.findById(80)).thenReturn(Optional.of(propostaDeB));

        TermoAcordoException exInexistente = assertThrows(
                TermoAcordoException.class,
                () -> service.criarRascunho(new CriarTermoAcordoRequest(50, 999, "Texto do termo"), auth)
        );
        assertEquals(HttpStatus.NOT_FOUND, exInexistente.getStatus());

        TermoAcordoException exIncompativel = assertThrows(
                TermoAcordoException.class,
                () -> service.criarRascunho(new CriarTermoAcordoRequest(50, 80, "Texto do termo"), auth)
        );
        assertEquals(HttpStatus.BAD_REQUEST, exIncompativel.getStatus());
        verify(termoAcordoRepository, never()).saveAndFlush(any());
    }

    @Test
    void deveRejeitarCriacaoParaPropostaRecusada() {
        Authentication auth = authEquipe(1, 10, "ROLE_ADMIN");
        Manifestacao manifestacao = criarManifestacao(50, 1, false, "RESOLVIDA");
        Proposta_solucao propostaRecusada = criarProposta(70, manifestacao, "RECUSADA");

        when(manifestacaoRepository.findById(50)).thenReturn(Optional.of(manifestacao));
        when(termoAcordoRepository.travarPropostaParaVersionamento(70, 50)).thenReturn(Optional.of(70));
        when(propostaRepository.findById(70)).thenReturn(Optional.of(propostaRecusada));

        TermoAcordoException ex = assertThrows(
                TermoAcordoException.class,
                () -> service.criarRascunho(new CriarTermoAcordoRequest(50, 70, "Texto"), auth)
        );
        assertEquals(HttpStatus.CONFLICT, ex.getStatus());
        verify(termoAcordoRepository, never()).saveAndFlush(any());
    }

    @Test
    void deveEditarRascunhoEBloquearEdicaoDeTermoEmitidoOuCancelado() {
        Authentication auth = authEquipe(1, 10, "ROLE_COLABORADOR");
        Manifestacao manifestacao = criarManifestacao(50, 1, false, "EM_ACORDO");
        OffsetDateTime agora = OffsetDateTime.now(ZoneOffset.UTC);

        TermoAcordo rascunho = new TermoAcordo(
                10, 70, 50, null, 1, "Texto inicial",
                StatusTermoAcordo.RASCUNHO, agora, agora, null, null
        );
        TermoAcordo emitido = new TermoAcordo(
                11, 70, 50, null, 1, "Texto emitido",
                StatusTermoAcordo.EMITIDO, agora, agora, agora, null
        );
        TermoAcordo cancelado = new TermoAcordo(
                12, 70, 50, null, 1, "Texto cancelado",
                StatusTermoAcordo.CANCELADO, agora, agora, null, agora
        );

        when(manifestacaoRepository.findById(50)).thenReturn(Optional.of(manifestacao));
        when(termoAcordoRepository.findById(10)).thenReturn(Optional.of(rascunho));
        when(termoAcordoRepository.findById(11)).thenReturn(Optional.of(emitido));
        when(termoAcordoRepository.findById(12)).thenReturn(Optional.of(cancelado));
        when(termoAcordoRepository.saveAndFlush(rascunho)).thenReturn(rascunho);

        TermoAcordoResponse atualizado = service.atualizarRascunho(
                10,
                new AtualizarTermoAcordoRequest("Texto revisado"),
                auth
        );
        assertEquals("Texto revisado", atualizado.conteudo());
        assertEquals(StatusTermoAcordo.RASCUNHO, atualizado.statusTermo());

        TermoAcordoException exEmitido = assertThrows(
                TermoAcordoException.class,
                () -> service.atualizarRascunho(11, new AtualizarTermoAcordoRequest("Tentativa"), auth)
        );
        assertEquals(HttpStatus.CONFLICT, exEmitido.getStatus());

        TermoAcordoException exCancelado = assertThrows(
                TermoAcordoException.class,
                () -> service.atualizarRascunho(12, new AtualizarTermoAcordoRequest("Tentativa"), auth)
        );
        assertEquals(HttpStatus.CONFLICT, exCancelado.getStatus());
    }

    @Test
    void deveEmitirRascunhoSemAlterarStatusDaManifestacaoEBloquearReemissao() {
        Authentication auth = authEquipe(1, 10, "ROLE_RESPONSAVEL");
        Manifestacao manifestacao = criarManifestacao(50, 1, false, "RESOLVIDA");
        Proposta_solucao proposta = criarProposta(70, manifestacao, false, "ACEITA");
        OffsetDateTime agora = OffsetDateTime.now(ZoneOffset.UTC);

        TermoAcordo rascunho = new TermoAcordo(
                10, 70, 50, null, 1, "Termo definitivo",
                StatusTermoAcordo.RASCUNHO, agora, agora, null, null
        );

        when(manifestacaoRepository.findById(50)).thenReturn(Optional.of(manifestacao));
        when(termoAcordoRepository.findById(10)).thenReturn(Optional.of(rascunho));
        when(termoAcordoRepository.travarPropostaParaVersionamento(70, 50)).thenReturn(Optional.of(70));
        when(propostaRepository.findById(70)).thenReturn(Optional.of(proposta));
        when(termoAcordoRepository.existsByIdPropostaAndStatusTermo(70, StatusTermoAcordo.EMITIDO))
                .thenReturn(false);
        when(termoAcordoRepository.saveAndFlush(rascunho)).thenReturn(rascunho);

        TermoAcordoResponse emitido = service.emitir(10, auth);
        assertEquals(StatusTermoAcordo.EMITIDO, emitido.statusTermo());
        assertEquals("RESOLVIDA", manifestacao.getStatus());
        verify(manifestacaoRepository, never()).save(any());

        TermoAcordoException exJaEmitido = assertThrows(
                TermoAcordoException.class,
                () -> service.emitir(10, auth)
        );
        assertEquals(HttpStatus.CONFLICT, exJaEmitido.getStatus());
    }

    @Test
    void deveCancelarRascunhoEOuEmitidoEBloquearCancelamentoDuplicado() {
        Authentication auth = authEquipe(1, 10, "ROLE_ADMIN");
        Manifestacao manifestacao = criarManifestacao(50, 1, false, "EM_ACORDO");
        OffsetDateTime agora = OffsetDateTime.now(ZoneOffset.UTC);

        TermoAcordo emitido = new TermoAcordo(
                11, 70, 50, null, 1, "Termo emitido",
                StatusTermoAcordo.EMITIDO, agora, agora, agora, null
        );

        when(manifestacaoRepository.findById(50)).thenReturn(Optional.of(manifestacao));
        when(termoAcordoRepository.findById(11)).thenReturn(Optional.of(emitido));
        when(termoAcordoRepository.saveAndFlush(emitido)).thenReturn(emitido);

        TermoAcordoResponse cancelado = service.cancelar(11, auth);
        assertEquals(StatusTermoAcordo.CANCELADO, cancelado.statusTermo());

        TermoAcordoException exDuplicado = assertThrows(
                TermoAcordoException.class,
                () -> service.cancelar(11, auth)
        );
        assertEquals(HttpStatus.CONFLICT, exDuplicado.getStatus());
    }

    @Test
    void devePermitirExclusaoSomenteDeRascunho() {
        Authentication auth = authEquipe(1, 10, "ROLE_ADMIN");
        Manifestacao manifestacao = criarManifestacao(50, 1, false, "EM_ACORDO");
        OffsetDateTime agora = OffsetDateTime.now(ZoneOffset.UTC);

        TermoAcordo rascunho = new TermoAcordo(
                10, 70, 50, null, 1, "Rascunho",
                StatusTermoAcordo.RASCUNHO, agora, agora, null, null
        );
        TermoAcordo emitido = new TermoAcordo(
                11, 70, 50, null, 1, "Emitido",
                StatusTermoAcordo.EMITIDO, agora, agora, agora, null
        );

        when(manifestacaoRepository.findById(50)).thenReturn(Optional.of(manifestacao));
        when(termoAcordoRepository.findById(10)).thenReturn(Optional.of(rascunho));
        when(termoAcordoRepository.findById(11)).thenReturn(Optional.of(emitido));

        service.excluirRascunho(10, auth);
        verify(termoAcordoRepository).delete(rascunho);
        verify(termoAcordoRepository).flush();

        TermoAcordoException exEmitido = assertThrows(
                TermoAcordoException.class,
                () -> service.excluirRascunho(11, auth)
        );
        assertEquals(HttpStatus.CONFLICT, exEmitido.getStatus());
        verify(termoAcordoRepository, never()).delete(emitido);
    }

    @Test
    void deveVersionarTermoEmitidoPreservandoVersaoAnterior() {
        Authentication auth = authEquipe(1, 10, "ROLE_RESPONSAVEL");
        Manifestacao manifestacao = criarManifestacao(50, 1, false, "RESOLVIDA");
        Proposta_solucao proposta = criarProposta(70, manifestacao, false, "ACEITA");
        OffsetDateTime agora = OffsetDateTime.now(ZoneOffset.UTC);

        TermoAcordo versao1 = new TermoAcordo(
                11, 70, 50, null, 1, "Texto da versão 1",
                StatusTermoAcordo.EMITIDO, agora, agora, agora, null
        );

        when(manifestacaoRepository.findById(50)).thenReturn(Optional.of(manifestacao));
        when(propostaRepository.findById(70)).thenReturn(Optional.of(proposta));
        when(termoAcordoRepository.findById(11)).thenReturn(Optional.of(versao1));
        when(termoAcordoRepository.travarPropostaParaVersionamento(70, 50)).thenReturn(Optional.of(70));
        when(termoAcordoRepository.findMaxVersaoByIdProposta(70)).thenReturn(1);
        when(termoAcordoRepository.saveAndFlush(any(TermoAcordo.class))).thenAnswer(inv -> {
            TermoAcordo t = inv.getArgument(0);
            return new TermoAcordo(
                    12, t.getIdProposta(), t.getIdManifestacao(), null,
                    t.getVersao(), t.getConteudo(), t.getStatusTermo(),
                    agora, agora, null, null
            );
        });

        TermoAcordoResponse versao2 = service.criarNovaVersao(
                11,
                new CriarVersaoTermoAcordoRequest("Texto revisado da versão 2"),
                auth
        );

        assertEquals(12, versao2.idTermo());
        assertEquals(2, versao2.versao());
        assertEquals(StatusTermoAcordo.RASCUNHO, versao2.statusTermo());
        assertEquals("Texto revisado da versão 2", versao2.conteudo());
        // Versão 1 original permanece intacta
        assertEquals("Texto da versão 1", versao1.getConteudo());
        assertEquals(StatusTermoAcordo.EMITIDO, versao1.getStatusTermo());
    }

    @Test
    void deveTraduzirViolacaoDeIntegridadeConcorrenteParaConflict409() {
        Authentication auth = authEquipe(1, 10, "ROLE_ADMIN");
        Manifestacao manifestacao = criarManifestacao(50, 1, false, "RESOLVIDA");
        Proposta_solucao proposta = criarProposta(70, manifestacao, false, "ACEITA");

        when(manifestacaoRepository.findById(50)).thenReturn(Optional.of(manifestacao));
        when(propostaRepository.findById(70)).thenReturn(Optional.of(proposta));
        when(termoAcordoRepository.travarPropostaParaVersionamento(70, 50)).thenReturn(Optional.of(70));
        when(termoAcordoRepository.findMaxVersaoByIdProposta(70)).thenReturn(1);
        when(termoAcordoRepository.saveAndFlush(any(TermoAcordo.class)))
                .thenThrow(new DataIntegrityViolationException("uq_termo_proposta_versao"));

        TermoAcordoException ex = assertThrows(
                TermoAcordoException.class,
                () -> service.criarRascunho(new CriarTermoAcordoRequest(50, 70, "Texto concorrente"), auth)
        );
        assertEquals(HttpStatus.CONFLICT, ex.getStatus());
    }

    @Test
    void deveBloquearAcessoNaoAutenticadoPerfilClienteEEmpresaDiferente() {
        // Sem autenticação -> 401
        TermoAcordoException exSemAuth = assertThrows(
                TermoAcordoException.class,
                () -> service.consultarPorId(10, null)
        );
        assertEquals(HttpStatus.UNAUTHORIZED, exSemAuth.getStatus());

        // Perfil CLIENTE -> 403
        Authentication authCliente = authEquipe(1, 20, "ROLE_CLIENTE");
        TermoAcordoException exCliente = assertThrows(
                TermoAcordoException.class,
                () -> service.consultarPorId(10, authCliente)
        );
        assertEquals(HttpStatus.FORBIDDEN, exCliente.getStatus());

        // Usuário da empresa 1 tentando consultar termo da empresa 2 -> 404 (isolamento multiempresa)
        Authentication authEmpresa1 = authEquipe(1, 10, "ROLE_ADMIN");
        Manifestacao manifestacaoEmpresa2 = criarManifestacao(60, 2, false, "EM_ACORDO");
        OffsetDateTime agora = OffsetDateTime.now(ZoneOffset.UTC);
        TermoAcordo termoEmpresa2 = new TermoAcordo(
                99, 80, 60, null, 1, "Termo confidencial empresa 2",
                StatusTermoAcordo.RASCUNHO, agora, agora, null, null
        );

        when(termoAcordoRepository.findById(99)).thenReturn(Optional.of(termoEmpresa2));
        when(manifestacaoRepository.findById(60)).thenReturn(Optional.of(manifestacaoEmpresa2));

        TermoAcordoException exOutraEmpresa = assertThrows(
                TermoAcordoException.class,
                () -> service.consultarPorId(99, authEmpresa1)
        );
        assertEquals(HttpStatus.NOT_FOUND, exOutraEmpresa.getStatus());
    }

    @Test
    void deveListarTermosDaManifestacaoComESemFiltroDeProposta() {
        Authentication auth = authEquipe(1, 10, "ROLE_RESPONSAVEL");
        Manifestacao manifestacao = criarManifestacao(50, 1, true, "EM_ACORDO");
        Proposta_solucao proposta = criarProposta(70, manifestacao, "ACEITA");
        OffsetDateTime agora = OffsetDateTime.now(ZoneOffset.UTC);

        TermoAcordo v2 = new TermoAcordo(12, 70, 50, null, 2, "Versão 2", StatusTermoAcordo.RASCUNHO, agora, agora, null, null);
        TermoAcordo v1 = new TermoAcordo(11, 70, 50, null, 1, "Versão 1", StatusTermoAcordo.EMITIDO, agora, agora, agora, null);

        when(manifestacaoRepository.findById(50)).thenReturn(Optional.of(manifestacao));
        when(propostaRepository.findById(70)).thenReturn(Optional.of(proposta));
        when(termoAcordoRepository.findByIdManifestacaoOrderByIdPropostaAscVersaoDesc(50))
                .thenReturn(List.of(v2, v1));
        when(termoAcordoRepository.findByIdManifestacaoAndIdPropostaOrderByVersaoDesc(50, 70))
                .thenReturn(List.of(v2, v1));

        List<TermoAcordoResponse> todos = service.listarPorManifestacao(50, null, auth);
        assertEquals(2, todos.size());
        assertEquals(2, todos.get(0).versao());

        List<TermoAcordoResponse> filtrados = service.listarPorManifestacao(50, 70, auth);
        assertEquals(2, filtrados.size());
    }

    @Test
    void deveRejeitarCriacaoParaManifestacaoInelegivelOuPropostaNaoEfetiva() {
        Authentication auth = authEquipe(1, 10, "ROLE_ADMIN");
        Manifestacao recebida = criarManifestacao(50, 1, false, "RECEBIDO");
        Manifestacao emAcordo = criarManifestacao(51, 1, false, "EM_ACORDO");
        Manifestacao aguardandoAssinatura = criarManifestacao(52, 1, false, "AGUARDANDO_ASSINATURA");
        Manifestacao resolvida = criarManifestacao(53, 1, false, "RESOLVIDA");

        Proposta_solucao aceitaEmRecebida = criarProposta(70, recebida, true, "ACEITA");
        Proposta_solucao aceitaEmAcordo = criarProposta(71, emAcordo, true, "ACEITA");
        Proposta_solucao semAcordoEmAguardando = criarProposta(72, aguardandoAssinatura, false, "ACEITA");
        Proposta_solucao pendenteEmAguardando = criarProposta(75, aguardandoAssinatura, true, "PENDENTE");
        Proposta_solucao pendenteEmResolvida = criarProposta(73, resolvida, false, "PENDENTE");
        Proposta_solucao aguardandoEmResolvida = criarProposta(74, resolvida, true, "AGUARDANDO_ACORDO");

        when(manifestacaoRepository.findById(50)).thenReturn(Optional.of(recebida));
        when(manifestacaoRepository.findById(51)).thenReturn(Optional.of(emAcordo));
        when(manifestacaoRepository.findById(52)).thenReturn(Optional.of(aguardandoAssinatura));
        when(manifestacaoRepository.findById(53)).thenReturn(Optional.of(resolvida));
        when(termoAcordoRepository.travarPropostaParaVersionamento(70, 50)).thenReturn(Optional.of(70));
        when(termoAcordoRepository.travarPropostaParaVersionamento(71, 51)).thenReturn(Optional.of(71));
        when(termoAcordoRepository.travarPropostaParaVersionamento(72, 52)).thenReturn(Optional.of(72));
        when(termoAcordoRepository.travarPropostaParaVersionamento(75, 52)).thenReturn(Optional.of(75));
        when(termoAcordoRepository.travarPropostaParaVersionamento(73, 53)).thenReturn(Optional.of(73));
        when(termoAcordoRepository.travarPropostaParaVersionamento(74, 53)).thenReturn(Optional.of(74));
        when(propostaRepository.findById(70)).thenReturn(Optional.of(aceitaEmRecebida));
        when(propostaRepository.findById(71)).thenReturn(Optional.of(aceitaEmAcordo));
        when(propostaRepository.findById(72)).thenReturn(Optional.of(semAcordoEmAguardando));
        when(propostaRepository.findById(75)).thenReturn(Optional.of(pendenteEmAguardando));
        when(propostaRepository.findById(73)).thenReturn(Optional.of(pendenteEmResolvida));
        when(propostaRepository.findById(74)).thenReturn(Optional.of(aguardandoEmResolvida));

        assertEquals(HttpStatus.CONFLICT, assertThrows(
                TermoAcordoException.class,
                () -> service.criarRascunho(new CriarTermoAcordoRequest(50, 70, "Texto"), auth)
        ).getStatus());

        assertEquals(HttpStatus.CONFLICT, assertThrows(
                TermoAcordoException.class,
                () -> service.criarRascunho(new CriarTermoAcordoRequest(51, 71, "Texto"), auth)
        ).getStatus());

        assertEquals(HttpStatus.CONFLICT, assertThrows(
                TermoAcordoException.class,
                () -> service.criarRascunho(new CriarTermoAcordoRequest(52, 72, "Texto"), auth)
        ).getStatus());

        assertEquals(HttpStatus.CONFLICT, assertThrows(
                TermoAcordoException.class,
                () -> service.criarRascunho(new CriarTermoAcordoRequest(52, 75, "Texto"), auth)
        ).getStatus());

        assertEquals(HttpStatus.CONFLICT, assertThrows(
                TermoAcordoException.class,
                () -> service.criarRascunho(new CriarTermoAcordoRequest(53, 73, "Texto"), auth)
        ).getStatus());

        assertEquals(HttpStatus.CONFLICT, assertThrows(
                TermoAcordoException.class,
                () -> service.criarRascunho(new CriarTermoAcordoRequest(53, 74, "Texto"), auth)
        ).getStatus());

        verify(termoAcordoRepository, never()).saveAndFlush(any());
    }

    @Test
    void deveRejeitarEmissaoParaTermoCanceladoPropostaInvalidaManifestacaoInelegivelOuOutroTermoEmitido() {
        Authentication auth = authEquipe(1, 10, "ROLE_RESPONSAVEL");
        Manifestacao resolvida = criarManifestacao(50, 1, false, "RESOLVIDA");
        Manifestacao emAcordo = criarManifestacao(51, 1, false, "EM_ACORDO");
        Manifestacao aguardandoAssinatura = criarManifestacao(52, 1, false, "AGUARDANDO_ASSINATURA");
        OffsetDateTime agora = OffsetDateTime.now(ZoneOffset.UTC);

        TermoAcordo cancelado = new TermoAcordo(1, 70, 50, null, 1, "Texto", StatusTermoAcordo.CANCELADO, agora, agora, null, agora);
        TermoAcordo rascunhoRecusada = new TermoAcordo(2, 71, 50, null, 1, "Texto", StatusTermoAcordo.RASCUNHO, agora, agora, null, null);
        TermoAcordo rascunhoPendente = new TermoAcordo(3, 72, 50, null, 1, "Texto", StatusTermoAcordo.RASCUNHO, agora, agora, null, null);
        TermoAcordo rascunhoEmAcordo = new TermoAcordo(4, 73, 51, null, 1, "Texto", StatusTermoAcordo.RASCUNHO, agora, agora, null, null);
        TermoAcordo rascunhoAguardandoSemAcordo = new TermoAcordo(5, 74, 52, null, 1, "Texto", StatusTermoAcordo.RASCUNHO, agora, agora, null, null);
        TermoAcordo rascunhoOutroEmitido = new TermoAcordo(6, 75, 50, null, 2, "Texto v2", StatusTermoAcordo.RASCUNHO, agora, agora, null, null);

        when(manifestacaoRepository.findById(50)).thenReturn(Optional.of(resolvida));
        when(manifestacaoRepository.findById(51)).thenReturn(Optional.of(emAcordo));
        when(manifestacaoRepository.findById(52)).thenReturn(Optional.of(aguardandoAssinatura));
        when(termoAcordoRepository.findById(1)).thenReturn(Optional.of(cancelado));
        when(termoAcordoRepository.findById(2)).thenReturn(Optional.of(rascunhoRecusada));
        when(termoAcordoRepository.findById(3)).thenReturn(Optional.of(rascunhoPendente));
        when(termoAcordoRepository.findById(4)).thenReturn(Optional.of(rascunhoEmAcordo));
        when(termoAcordoRepository.findById(5)).thenReturn(Optional.of(rascunhoAguardandoSemAcordo));
        when(termoAcordoRepository.findById(6)).thenReturn(Optional.of(rascunhoOutroEmitido));

        when(termoAcordoRepository.travarPropostaParaVersionamento(71, 50)).thenReturn(Optional.of(71));
        when(termoAcordoRepository.travarPropostaParaVersionamento(72, 50)).thenReturn(Optional.of(72));
        when(termoAcordoRepository.travarPropostaParaVersionamento(73, 51)).thenReturn(Optional.of(73));
        when(termoAcordoRepository.travarPropostaParaVersionamento(74, 52)).thenReturn(Optional.of(74));
        when(termoAcordoRepository.travarPropostaParaVersionamento(75, 50)).thenReturn(Optional.of(75));

        when(propostaRepository.findById(71)).thenReturn(Optional.of(criarProposta(71, resolvida, false, "RECUSADA")));
        when(propostaRepository.findById(72)).thenReturn(Optional.of(criarProposta(72, resolvida, false, "PENDENTE")));
        when(propostaRepository.findById(73)).thenReturn(Optional.of(criarProposta(73, emAcordo, true, "ACEITA")));
        when(propostaRepository.findById(74)).thenReturn(Optional.of(criarProposta(74, aguardandoAssinatura, false, "ACEITA")));
        when(propostaRepository.findById(75)).thenReturn(Optional.of(criarProposta(75, resolvida, false, "CONCLUIDA")));
        when(termoAcordoRepository.existsByIdPropostaAndStatusTermo(75, StatusTermoAcordo.EMITIDO))
                .thenReturn(true);

        for (int idTermo : List.of(1, 2, 3, 4, 5, 6)) {
            TermoAcordoException ex = assertThrows(
                    TermoAcordoException.class,
                    () -> service.emitir(idTermo, auth)
            );
            assertEquals(HttpStatus.CONFLICT, ex.getStatus(), "Esperado 409 para idTermo=" + idTermo);
        }

        verify(termoAcordoRepository, never()).saveAndFlush(any());
    }

    @Test
    void deveGarantirLockPessimistaAntesDeLerPropostaParaEvitarToctou() {
        Authentication auth = authEquipe(1, 10, "ROLE_RESPONSAVEL");
        Manifestacao manifestacao = criarManifestacao(50, 1, false, "RESOLVIDA");
        Proposta_solucao proposta = criarProposta(70, manifestacao, false, "CONCLUIDA");
        OffsetDateTime agora = OffsetDateTime.now(ZoneOffset.UTC);

        when(manifestacaoRepository.findById(50)).thenReturn(Optional.of(manifestacao));
        when(termoAcordoRepository.travarPropostaParaVersionamento(70, 50)).thenReturn(Optional.of(70));
        when(propostaRepository.findById(70)).thenReturn(Optional.of(proposta));
        when(termoAcordoRepository.findMaxVersaoByIdProposta(70)).thenReturn(0);
        when(termoAcordoRepository.saveAndFlush(any(TermoAcordo.class))).thenAnswer(inv -> {
            TermoAcordo t = inv.getArgument(0);
            return new TermoAcordo(
                    100, t.getIdProposta(), t.getIdManifestacao(), null,
                    t.getVersao(), t.getConteudo(), t.getStatusTermo(),
                    agora, agora, null, null
            );
        });

        TermoAcordoResponse resposta = service.criarRascunho(
                new CriarTermoAcordoRequest(50, 70, "Compatível com RESOLVIDA + CONCLUIDA"),
                auth
        );
        assertEquals(100, resposta.idTermo());

        InOrder ordem = inOrder(termoAcordoRepository, propostaRepository);
        ordem.verify(termoAcordoRepository).travarPropostaParaVersionamento(70, 50);
        ordem.verify(propostaRepository).findById(70);
        ordem.verify(termoAcordoRepository).findMaxVersaoByIdProposta(70);
        ordem.verify(termoAcordoRepository).saveAndFlush(any(TermoAcordo.class));
    }

    @Test
    void deveCancelarRascunhoEImpedirExclusaoDeTermoCancelado() {
        Authentication auth = authEquipe(1, 10, "ROLE_ADMIN");
        Manifestacao manifestacao = criarManifestacao(50, 1, false, "EM_ACORDO");
        OffsetDateTime agora = OffsetDateTime.now(ZoneOffset.UTC);

        TermoAcordo rascunho = new TermoAcordo(
                10, 70, 50, null, 1, "Rascunho a cancelar",
                StatusTermoAcordo.RASCUNHO, agora, agora, null, null
        );

        when(manifestacaoRepository.findById(50)).thenReturn(Optional.of(manifestacao));
        when(termoAcordoRepository.findById(10)).thenReturn(Optional.of(rascunho));
        when(termoAcordoRepository.saveAndFlush(rascunho)).thenReturn(rascunho);

        TermoAcordoResponse cancelado = service.cancelar(10, auth);
        assertEquals(StatusTermoAcordo.CANCELADO, cancelado.statusTermo());

        TermoAcordoException exExcluirCancelado = assertThrows(
                TermoAcordoException.class,
                () -> service.excluirRascunho(10, auth)
        );
        assertEquals(HttpStatus.CONFLICT, exExcluirCancelado.getStatus());
        verify(termoAcordoRepository, never()).delete(any());
    }

    @Test
    void deveClonarConteudoBaseNaNovaVersaoQuandoOmitidoERejeitarConteudoBrancoOuPropostaRecusada() {
        Authentication auth = authEquipe(1, 10, "ROLE_RESPONSAVEL");
        Manifestacao manifestacao = criarManifestacao(50, 1, false, "RESOLVIDA");
        Proposta_solucao propostaAceita = criarProposta(70, manifestacao, false, "ACEITA");
        Proposta_solucao propostaRecusada = criarProposta(71, manifestacao, false, "RECUSADA");
        OffsetDateTime agora = OffsetDateTime.now(ZoneOffset.UTC);

        TermoAcordo baseAceita = new TermoAcordo(
                11, 70, 50, null, 1, "Texto base original",
                StatusTermoAcordo.EMITIDO, agora, agora, agora, null
        );
        TermoAcordo baseRecusada = new TermoAcordo(
                12, 71, 50, null, 1, "Texto base recusada",
                StatusTermoAcordo.RASCUNHO, agora, agora, null, null
        );

        when(manifestacaoRepository.findById(50)).thenReturn(Optional.of(manifestacao));
        when(termoAcordoRepository.findById(11)).thenReturn(Optional.of(baseAceita));
        when(termoAcordoRepository.findById(12)).thenReturn(Optional.of(baseRecusada));
        when(termoAcordoRepository.travarPropostaParaVersionamento(70, 50)).thenReturn(Optional.of(70));
        when(termoAcordoRepository.travarPropostaParaVersionamento(71, 50)).thenReturn(Optional.of(71));
        when(propostaRepository.findById(70)).thenReturn(Optional.of(propostaAceita));
        when(propostaRepository.findById(71)).thenReturn(Optional.of(propostaRecusada));
        when(termoAcordoRepository.findMaxVersaoByIdProposta(70)).thenReturn(1);
        when(termoAcordoRepository.saveAndFlush(any(TermoAcordo.class))).thenAnswer(inv -> {
            TermoAcordo t = inv.getArgument(0);
            return new TermoAcordo(
                    13, t.getIdProposta(), t.getIdManifestacao(), null,
                    t.getVersao(), t.getConteudo(), t.getStatusTermo(),
                    agora, agora, null, null
            );
        });

        // Request null -> clona texto da versão base
        TermoAcordoResponse clonada = service.criarNovaVersao(11, null, auth);
        assertEquals("Texto base original", clonada.conteudo());
        assertEquals(2, clonada.versao());

        // Conteúdo em branco -> 400 Bad Request
        TermoAcordoException exBranco = assertThrows(
                TermoAcordoException.class,
                () -> service.criarNovaVersao(11, new CriarVersaoTermoAcordoRequest("   "), auth)
        );
        assertEquals(HttpStatus.BAD_REQUEST, exBranco.getStatus());

        // Proposta recusada -> 409 Conflict
        TermoAcordoException exRecusada = assertThrows(
                TermoAcordoException.class,
                () -> service.criarNovaVersao(12, new CriarVersaoTermoAcordoRequest("Novo texto"), auth)
        );
        assertEquals(HttpStatus.CONFLICT, exRecusada.getStatus());
    }

    @Test
    void deveTraduzirJpaSystemExceptionDeTriggerParaConflict409() {
        Authentication auth = authEquipe(1, 10, "ROLE_ADMIN");
        Manifestacao manifestacao = criarManifestacao(50, 1, false, "RESOLVIDA");
        Proposta_solucao proposta = criarProposta(70, manifestacao, false, "CONCLUIDA");
        OffsetDateTime agora = OffsetDateTime.now(ZoneOffset.UTC);

        when(manifestacaoRepository.findById(50)).thenReturn(Optional.of(manifestacao));
        when(termoAcordoRepository.travarPropostaParaVersionamento(70, 50)).thenReturn(Optional.of(70));
        when(propostaRepository.findById(70)).thenReturn(Optional.of(proposta));
        when(termoAcordoRepository.findMaxVersaoByIdProposta(70)).thenReturn(0);
        when(termoAcordoRepository.saveAndFlush(any(TermoAcordo.class)))
                .thenThrow(new JpaSystemException(new RuntimeException("Trigger trg_controlar_termo_acordo")));

        TermoAcordoException exSalvar = assertThrows(
                TermoAcordoException.class,
                () -> service.criarRascunho(new CriarTermoAcordoRequest(50, 70, "Texto"), auth)
        );
        assertEquals(HttpStatus.CONFLICT, exSalvar.getStatus());

        TermoAcordo rascunho = new TermoAcordo(
                10, 70, 50, null, 1, "Texto",
                StatusTermoAcordo.RASCUNHO, agora, agora, null, null
        );
        when(termoAcordoRepository.findById(10)).thenReturn(Optional.of(rascunho));
        doThrow(new JpaSystemException(new RuntimeException("Trigger delete")))
                .when(termoAcordoRepository).flush();

        TermoAcordoException exExcluir = assertThrows(
                TermoAcordoException.class,
                () -> service.excluirRascunho(10, auth)
        );
        assertEquals(HttpStatus.CONFLICT, exExcluir.getStatus());
    }

    @Test
    void deveValidarSessaoMalformadaAnonimaInativaEPerfilRebaixadoNoBanco() {
        // AnonymousAuthenticationToken -> 401
        Authentication anonimo = new AnonymousAuthenticationToken(
                "key", "anonymousUser", List.of(new SimpleGrantedAuthority("ROLE_ANONYMOUS"))
        );
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(
                TermoAcordoException.class,
                () -> service.consultarPorId(10, anonimo)
        ).getStatus());

        // authentication.getName() == null -> 401 sem NullPointerException
        Authentication nomeNulo = mock(Authentication.class);
        when(nomeNulo.isAuthenticated()).thenReturn(true);
        doReturn(List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))).when(nomeNulo).getAuthorities();
        when(nomeNulo.getName()).thenReturn(null);
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(
                TermoAcordoException.class,
                () -> service.consultarPorId(10, nomeNulo)
        ).getStatus());

        // Principal sem separador ":" e com IDs não numéricos -> 401
        Authentication semSeparador = UsernamePasswordAuthenticationToken.authenticated(
                "invalido", null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))
        );
        Authentication naoNumerico = UsernamePasswordAuthenticationToken.authenticated(
                "abc:def", null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))
        );
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(
                TermoAcordoException.class,
                () -> service.consultarPorId(10, semSeparador)
        ).getStatus());
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(
                TermoAcordoException.class,
                () -> service.consultarPorId(10, naoNumerico)
        ).getStatus());

        // Usuário inativo no banco -> 401
        Usuario inativo = mock(Usuario.class);
        when(inativo.getIdEmpresa()).thenReturn(1);
        when(inativo.getAtivo()).thenReturn(false);
        when(inativo.getPerfilUsuario()).thenReturn("ADMIN");
        when(usuarioRepository.findById(30)).thenReturn(Optional.of(inativo));
        Authentication authInativo = UsernamePasswordAuthenticationToken.authenticated(
                "1:30", null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))
        );
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(
                TermoAcordoException.class,
                () -> service.consultarPorId(10, authInativo)
        ).getStatus());

        // Usuário de outra empresa no banco -> 401
        Usuario outraEmpresa = mock(Usuario.class);
        when(outraEmpresa.getIdEmpresa()).thenReturn(2);
        when(outraEmpresa.getAtivo()).thenReturn(true);
        when(outraEmpresa.getPerfilUsuario()).thenReturn("ADMIN");
        when(usuarioRepository.findById(31)).thenReturn(Optional.of(outraEmpresa));
        Authentication authEmpresaDivergente = UsernamePasswordAuthenticationToken.authenticated(
                "1:31", null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))
        );
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(
                TermoAcordoException.class,
                () -> service.consultarPorId(10, authEmpresaDivergente)
        ).getStatus());

        // Usuário com sessão ROLE_ADMIN mas perfil rebaixado no banco para CLIENTE -> 403
        Usuario rebaixado = mock(Usuario.class);
        when(rebaixado.getIdEmpresa()).thenReturn(1);
        when(rebaixado.getAtivo()).thenReturn(true);
        when(rebaixado.getPerfilUsuario()).thenReturn("CLIENTE");
        when(usuarioRepository.findById(32)).thenReturn(Optional.of(rebaixado));
        Authentication authRebaixado = UsernamePasswordAuthenticationToken.authenticated(
                "1:32", null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))
        );
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(
                TermoAcordoException.class,
                () -> service.consultarPorId(10, authRebaixado)
        ).getStatus());
    }

    @Test
    void deveOcultarPropostaDeOutraEmpresaCom404() {
        Authentication authEmpresa1 = authEquipe(1, 10, "ROLE_ADMIN");
        Manifestacao manifestacaoEmpresa1 = criarManifestacao(50, 1, false, "RESOLVIDA");
        Manifestacao manifestacaoEmpresa2 = criarManifestacao(60, 2, false, "RESOLVIDA");
        Proposta_solucao propostaEmpresa2 = criarProposta(88, manifestacaoEmpresa2, false, "ACEITA");

        when(manifestacaoRepository.findById(50)).thenReturn(Optional.of(manifestacaoEmpresa1));
        when(termoAcordoRepository.travarPropostaParaVersionamento(88, 50)).thenReturn(Optional.empty());
        when(propostaRepository.findById(88)).thenReturn(Optional.of(propostaEmpresa2));

        TermoAcordoException ex = assertThrows(
                TermoAcordoException.class,
                () -> service.criarRascunho(new CriarTermoAcordoRequest(50, 88, "Texto"), authEmpresa1)
        );
        assertEquals(HttpStatus.NOT_FOUND, ex.getStatus());
        verify(termoAcordoRepository, never()).saveAndFlush(any());
    }

    @Test
    void deveGerarRascunhoAutomaticoParaReclamacaoResolvidaPreservandoDadosSemInformacoesFicticias() {
        Authentication auth = authEquipe(1, 10, "ROLE_RESPONSAVEL");
        LocalDateTime dataRegistro = LocalDateTime.of(2026, 12, 1, 10, 30);
        LocalDateTime dataSolucao = LocalDateTime.of(2026, 12, 2, 14, 15);

        Manifestacao resolvidaAnonima = new Manifestacao(
                50, 1, 1, null, 10, "RECLAMACAO", "RESOLVIDA", "MEDIA",
                "Relato bruto original.", "Alteração de horário sem aviso prévio.",
                null, null, 0, null, null,
                dataRegistro, dataRegistro, "WEB", "987654321", true, "CONCLUIDO", null
        );
        Proposta_solucao solucaoConcluida = new Proposta_solucao(
                70, resolvidaAnonima,
                "Restabelecimento do turno anterior registrado pela equipe.",
                false, "CONCLUIDA", dataSolucao, dataSolucao
        );

        when(manifestacaoRepository.findById(50)).thenReturn(Optional.of(resolvidaAnonima));
        when(propostaRepository.findByManifestacao_IdManifestacao(50)).thenReturn(List.of(solucaoConcluida));
        when(termoAcordoRepository.travarPropostaParaVersionamento(70, 50)).thenReturn(Optional.of(70));
        when(propostaRepository.findById(70)).thenReturn(Optional.of(solucaoConcluida));
        when(termoAcordoRepository.findMaxVersaoByIdProposta(70)).thenReturn(0);

        OffsetDateTime agora = OffsetDateTime.now(ZoneOffset.UTC);
        when(termoAcordoRepository.saveAndFlush(any(TermoAcordo.class))).thenAnswer(inv -> {
            TermoAcordo t = inv.getArgument(0);
            return new TermoAcordo(
                    200, t.getIdProposta(), t.getIdManifestacao(), null,
                    t.getVersao(), t.getConteudo(), t.getStatusTermo(),
                    agora, agora, null, null
            );
        });

        TermoAcordoResponse gerado = service.gerarRascunhoAutomatico(50, null, auth);

        assertEquals(200, gerado.idTermo());
        assertEquals(70, gerado.idProposta());
        assertEquals(50, gerado.idManifestacao());
        assertEquals(1, gerado.versao());
        assertEquals(StatusTermoAcordo.RASCUNHO, gerado.statusTermo());
        assertTrue(gerado.manifestacaoAnonima());

        String texto = gerado.conteudo();
        assertTrue(texto.contains("TERMO DE ACORDO"));
        assertTrue(texto.contains("Protocolo: 987654321"));
        assertTrue(texto.contains("Modalidade do registro: Anônima"));
        assertTrue(texto.contains("Data de registro: 01/12/2026 10:30"));
        assertTrue(texto.contains("Alteração de horário sem aviso prévio."));
        assertTrue(texto.contains("Status da proposta: CONCLUIDA"));
        assertTrue(texto.contains("Data de registro da solução: 02/12/2026 14:15"));
        assertTrue(texto.contains("Restabelecimento do turno anterior registrado pela equipe."));

        // Garante que nenhuma cláusula, valor, prazo, resolução ou assinatura fictícia foi declarada
        assertFalse(texto.contains("R$"));
        assertFalse(texto.toUpperCase(java.util.Locale.ROOT).contains("RESOLVIDA"));
        assertFalse(texto.toUpperCase(java.util.Locale.ROOT).contains("ASSINADO"));
        assertFalse(texto.toUpperCase(java.util.Locale.ROOT).contains("ASSINATURA"));
        assertFalse(texto.contains("multa"));
        assertFalse(texto.contains("Relato bruto original."));

        verify(termoAcordoRepository).travarPropostaParaVersionamento(70, 50);
        verify(propostaRepository, never()).save(any());
    }

    @Test
    void deveUsarDescricaoOriginalQuandoTratadaAusenteESemInventarDatasQuandoNulas() {
        Authentication auth = authEquipe(1, 10, "ROLE_ADMIN");
        Manifestacao resolvidaSemTratada = new Manifestacao(
                51, 1, 1, 99, 10, "RECLAMACAO", "RESOLVIDA", null,
                "Atraso recorrente no pagamento do adicional.", "   ",
                null, null, 0, null, null,
                null, null, "WEB", "111222333", false, "PENDENTE", null
        );
        Proposta_solucao propostaAceita = new Proposta_solucao(
                71, resolvidaSemTratada,
                "Regularização confirmada na folha do mês corrente.",
                false, "ACEITA", null, null
        );

        when(manifestacaoRepository.findById(51)).thenReturn(Optional.of(resolvidaSemTratada));
        when(propostaRepository.findByManifestacao_IdManifestacao(51)).thenReturn(List.of(propostaAceita));
        when(termoAcordoRepository.travarPropostaParaVersionamento(71, 51)).thenReturn(Optional.of(71));
        when(propostaRepository.findById(71)).thenReturn(Optional.of(propostaAceita));
        when(termoAcordoRepository.findMaxVersaoByIdProposta(71)).thenReturn(0);

        OffsetDateTime agora = OffsetDateTime.now(ZoneOffset.UTC);
        when(termoAcordoRepository.saveAndFlush(any(TermoAcordo.class))).thenAnswer(inv -> {
            TermoAcordo t = inv.getArgument(0);
            return new TermoAcordo(
                    201, t.getIdProposta(), t.getIdManifestacao(), null,
                    t.getVersao(), t.getConteudo(), t.getStatusTermo(),
                    agora, agora, null, null
            );
        });

        TermoAcordoResponse gerado = service.gerarRascunhoAutomatico(51, null, auth);
        String texto = gerado.conteudo();

        assertTrue(texto.contains("Atraso recorrente no pagamento do adicional."));
        assertTrue(texto.contains("Regularização confirmada na folha do mês corrente."));
        assertTrue(texto.contains("Modalidade do registro: Identificada"));
        assertFalse(texto.contains("Data de registro:"));
        assertFalse(texto.contains("Data de registro da solução:"));
    }

    @Test
    void deveRejeitarGeracaoAutomaticaParaReclamacaoInelegivel() {
        Authentication auth = authEquipe(1, 10, "ROLE_RESPONSAVEL");
        Manifestacao recebida = criarManifestacao(50, 1, false, "RECEBIDO");
        Manifestacao emAcordo = criarManifestacao(51, 1, false, "EM_ACORDO");

        when(manifestacaoRepository.findById(50)).thenReturn(Optional.of(recebida));
        when(manifestacaoRepository.findById(51)).thenReturn(Optional.of(emAcordo));

        for (int idManifestacao : List.of(50, 51)) {
            TermoAcordoException ex = assertThrows(
                    TermoAcordoException.class,
                    () -> service.gerarRascunhoAutomatico(idManifestacao, null, auth)
            );
            assertEquals(HttpStatus.CONFLICT, ex.getStatus(), "Esperado 409 para idManifestacao=" + idManifestacao);
        }

        verify(termoAcordoRepository, never()).saveAndFlush(any());
        verify(propostaRepository, never()).save(any());
    }

    @Test
    void devePermitirGeracaoAutomaticaEmAguardandoAssinaturaComAcordoEEvitarDuplicacao() {
        Authentication auth = authEquipe(1, 10, "ROLE_RESPONSAVEL");
        Manifestacao aguardando = criarManifestacao(50, 1, true, "AGUARDANDO_ASSINATURA");
        Proposta_solucao propostaAcordo = new Proposta_solucao(
                70, aguardando, "Acordo de compensação de horas.", true, "ACEITA", null, null
        );

        when(manifestacaoRepository.findById(50)).thenReturn(Optional.of(aguardando));
        when(propostaRepository.findByManifestacao_IdManifestacao(50)).thenReturn(List.of(propostaAcordo));
        when(termoAcordoRepository.travarPropostaParaVersionamento(70, 50)).thenReturn(Optional.of(70));
        when(propostaRepository.findById(70)).thenReturn(Optional.of(propostaAcordo));
        when(termoAcordoRepository.existsByIdPropostaAndStatusTermo(70, StatusTermoAcordo.RASCUNHO))
                .thenReturn(false)
                .thenReturn(true);
        when(termoAcordoRepository.existsByIdPropostaAndStatusTermo(70, StatusTermoAcordo.EMITIDO))
                .thenReturn(false);
        when(termoAcordoRepository.findMaxVersaoByIdProposta(70)).thenReturn(0);

        OffsetDateTime agora = OffsetDateTime.now(ZoneOffset.UTC);
        when(termoAcordoRepository.saveAndFlush(any(TermoAcordo.class))).thenAnswer(inv -> {
            TermoAcordo t = inv.getArgument(0);
            return new TermoAcordo(
                    210, t.getIdProposta(), t.getIdManifestacao(), null,
                    t.getVersao(), t.getConteudo(), t.getStatusTermo(),
                    agora, agora, null, null
            );
        });

        TermoAcordoResponse gerado = service.gerarRascunhoAutomatico(50, null, auth);
        assertEquals(210, gerado.idTermo());
        assertEquals(StatusTermoAcordo.RASCUNHO, gerado.statusTermo());
        assertTrue(gerado.conteudo().contains("Acordo de compensação de horas."));
        assertFalse(gerado.conteudo().toUpperCase(java.util.Locale.ROOT).contains("RESOLVIDA"));
        assertFalse(gerado.conteudo().toUpperCase(java.util.Locale.ROOT).contains("ASSINADO"));

        // Segunda chamada quando já existe rascunho -> 409 Conflict (sem duplicação)
        TermoAcordoException exDuplicado = assertThrows(
                TermoAcordoException.class,
                () -> service.gerarRascunhoAutomatico(50, null, auth)
        );
        assertEquals(HttpStatus.CONFLICT, exDuplicado.getStatus());
        verify(termoAcordoRepository, times(1)).saveAndFlush(any(TermoAcordo.class));
    }

    @Test
    void deveRejeitarGeracaoAutomaticaParaReclamacaoResolvidaSemPropostaEfetivaSemCriarPropostaArtificial() {
        Authentication auth = authEquipe(1, 10, "ROLE_RESPONSAVEL");
        Manifestacao resolvidaSemProposta = criarManifestacao(50, 1, false, "RESOLVIDA");
        Manifestacao resolvidaSoComRecusada = criarManifestacao(51, 1, false, "RESOLVIDA");
        Proposta_solucao recusada = criarProposta(70, resolvidaSoComRecusada, false, "RECUSADA");
        Proposta_solucao pendente = criarProposta(71, resolvidaSoComRecusada, false, "PENDENTE");

        when(manifestacaoRepository.findById(50)).thenReturn(Optional.of(resolvidaSemProposta));
        when(manifestacaoRepository.findById(51)).thenReturn(Optional.of(resolvidaSoComRecusada));
        when(propostaRepository.findByManifestacao_IdManifestacao(50)).thenReturn(List.of());
        when(propostaRepository.findByManifestacao_IdManifestacao(51)).thenReturn(List.of(recusada, pendente));

        TermoAcordoException exSemProposta = assertThrows(
                TermoAcordoException.class,
                () -> service.gerarRascunhoAutomatico(50, null, auth)
        );
        assertEquals(HttpStatus.UNPROCESSABLE_CONTENT, exSemProposta.getStatus());

        TermoAcordoException exSemEfetiva = assertThrows(
                TermoAcordoException.class,
                () -> service.gerarRascunhoAutomatico(51, null, auth)
        );
        assertEquals(HttpStatus.UNPROCESSABLE_CONTENT, exSemEfetiva.getStatus());

        verify(propostaRepository, never()).save(any());
        verify(termoAcordoRepository, never()).saveAndFlush(any());
    }

    @Test
    void deveRejeitarGeracaoAutomaticaQuandoFaltarConteudoEssencial() {
        Authentication auth = authEquipe(1, 10, "ROLE_ADMIN");

        Manifestacao semProtocolo = new Manifestacao(
                50, 1, 1, null, 10, "RECLAMACAO", "RESOLVIDA", null,
                "Relato válido", null, null, null, 0, null, null,
                null, null, "WEB", "   ", true, "CONCLUIDO", null
        );
        Proposta_solucao solucao50 = criarProposta(70, semProtocolo, false, "CONCLUIDA");

        Manifestacao semRelato = new Manifestacao(
                51, 1, 1, null, 10, "RECLAMACAO", "RESOLVIDA", null,
                "   ", null, null, null, 0, null, null,
                null, null, "WEB", "123456789", true, "CONCLUIDO", null
        );
        Proposta_solucao solucao51 = criarProposta(71, semRelato, false, "CONCLUIDA");

        Manifestacao comRelato = criarManifestacao(52, 1, true, "RESOLVIDA");
        Proposta_solucao solucaoVazia = new Proposta_solucao(
                72, comRelato, "   ", false, "ACEITA", null, null
        );

        when(manifestacaoRepository.findById(50)).thenReturn(Optional.of(semProtocolo));
        when(manifestacaoRepository.findById(51)).thenReturn(Optional.of(semRelato));
        when(manifestacaoRepository.findById(52)).thenReturn(Optional.of(comRelato));
        when(propostaRepository.findByManifestacao_IdManifestacao(50)).thenReturn(List.of(solucao50));
        when(propostaRepository.findByManifestacao_IdManifestacao(51)).thenReturn(List.of(solucao51));
        when(propostaRepository.findByManifestacao_IdManifestacao(52)).thenReturn(List.of(solucaoVazia));
        when(termoAcordoRepository.travarPropostaParaVersionamento(70, 50)).thenReturn(Optional.of(70));
        when(termoAcordoRepository.travarPropostaParaVersionamento(71, 51)).thenReturn(Optional.of(71));
        when(termoAcordoRepository.travarPropostaParaVersionamento(72, 52)).thenReturn(Optional.of(72));
        when(propostaRepository.findById(70)).thenReturn(Optional.of(solucao50));
        when(propostaRepository.findById(71)).thenReturn(Optional.of(solucao51));
        when(propostaRepository.findById(72)).thenReturn(Optional.of(solucaoVazia));

        assertEquals(HttpStatus.UNPROCESSABLE_CONTENT, assertThrows(
                TermoAcordoException.class,
                () -> service.gerarRascunhoAutomatico(50, null, auth)
        ).getStatus());

        assertEquals(HttpStatus.UNPROCESSABLE_CONTENT, assertThrows(
                TermoAcordoException.class,
                () -> service.gerarRascunhoAutomatico(51, null, auth)
        ).getStatus());

        assertEquals(HttpStatus.UNPROCESSABLE_CONTENT, assertThrows(
                TermoAcordoException.class,
                () -> service.gerarRascunhoAutomatico(52, null, auth)
        ).getStatus());

        verify(termoAcordoRepository, never()).saveAndFlush(any());
    }

    @Test
    void deveSelecionarPropostaAceitaEntreMultiplasPropostasEValidarIncompatibilidadeNaGeracao() {
        Authentication auth = authEquipe(1, 10, "ROLE_RESPONSAVEL");
        Manifestacao resolvida = criarManifestacao(50, 1, false, "RESOLVIDA");
        Manifestacao outraManifestacao = criarManifestacao(51, 1, false, "RESOLVIDA");

        Proposta_solucao recusada = criarProposta(70, resolvida, false, "RECUSADA");
        Proposta_solucao concluida = criarProposta(71, resolvida, false, "CONCLUIDA");
        Proposta_solucao aceita = new Proposta_solucao(
                72, resolvida, "Solução aceita pelas partes.", false, "ACEITA", null, null
        );
        Proposta_solucao deOutraManifestacao = criarProposta(90, outraManifestacao, false, "ACEITA");

        when(manifestacaoRepository.findById(50)).thenReturn(Optional.of(resolvida));
        when(propostaRepository.findByManifestacao_IdManifestacao(50))
                .thenReturn(List.of(recusada, concluida, aceita));
        when(termoAcordoRepository.travarPropostaParaVersionamento(72, 50)).thenReturn(Optional.of(72));
        when(termoAcordoRepository.travarPropostaParaVersionamento(90, 50)).thenReturn(Optional.empty());
        when(propostaRepository.findById(72)).thenReturn(Optional.of(aceita));
        when(propostaRepository.findById(90)).thenReturn(Optional.of(deOutraManifestacao));
        when(termoAcordoRepository.findMaxVersaoByIdProposta(72)).thenReturn(0);

        OffsetDateTime agora = OffsetDateTime.now(ZoneOffset.UTC);
        when(termoAcordoRepository.saveAndFlush(any(TermoAcordo.class))).thenAnswer(inv -> {
            TermoAcordo t = inv.getArgument(0);
            return new TermoAcordo(
                    202, t.getIdProposta(), t.getIdManifestacao(), null,
                    t.getVersao(), t.getConteudo(), t.getStatusTermo(),
                    agora, agora, null, null
            );
        });

        TermoAcordoResponse gerado = service.gerarRascunhoAutomatico(50, null, auth);
        assertEquals(72, gerado.idProposta());
        assertTrue(gerado.conteudo().contains("Solução aceita pelas partes."));

        // Proposta explícita pertencente a outra manifestação -> 400 Bad Request
        TermoAcordoException exIncompativel = assertThrows(
                TermoAcordoException.class,
                () -> service.gerarRascunhoAutomatico(50, 90, auth)
        );
        assertEquals(HttpStatus.BAD_REQUEST, exIncompativel.getStatus());
    }

    @Test
    void deveValidarPreCondicoesDaGarantiaAutomaticaNoAceite() {
        Manifestacao aguardandoEmp1 = criarManifestacao(50, 1, false, "AGUARDANDO_ASSINATURA");
        Manifestacao aguardandoEmp2 = criarManifestacao(60, 2, false, "AGUARDANDO_ASSINATURA");
        Manifestacao resolvidaEmp1 = criarManifestacao(51, 1, false, "RESOLVIDA");

        Proposta_solucao deOutraEmpresa = criarProposta(80, aguardandoEmp2, true, "ACEITA");
        Proposta_solucao semAcordo = criarProposta(81, aguardandoEmp1, false, "ACEITA");
        Proposta_solucao emResolvida = criarProposta(82, resolvidaEmp1, true, "ACEITA");

        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(
                TermoAcordoException.class,
                () -> service.garantirTermoEmitidoParaTransicaoAguardandoAssinatura(aguardandoEmp1, deOutraEmpresa)
        ).getStatus());

        assertEquals(HttpStatus.CONFLICT, assertThrows(
                TermoAcordoException.class,
                () -> service.garantirTermoEmitidoParaTransicaoAguardandoAssinatura(aguardandoEmp1, semAcordo)
        ).getStatus());

        assertEquals(HttpStatus.CONFLICT, assertThrows(
                TermoAcordoException.class,
                () -> service.garantirTermoEmitidoParaTransicaoAguardandoAssinatura(resolvidaEmp1, emResolvida)
        ).getStatus());

        verify(termoAcordoRepository, never()).saveAndFlush(any());
    }
}
