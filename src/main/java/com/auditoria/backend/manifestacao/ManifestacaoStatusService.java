package com.auditoria.backend.manifestacao;

import com.auditoria.backend.solucao.Proposta_solucao;
import com.auditoria.backend.termoacordo.TermoAcordoException;
import com.auditoria.backend.termoacordo.TermoAcordoService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Serviço transacional centralizado responsável por todas as transições de
 * status de {@link Manifestacao} no backend.
 *
 * Regra obrigatória de domínio: sempre que uma manifestação entrar no status
 * {@code AGUARDANDO_ASSINATURA} a partir de outro status, por qualquer fluxo do
 * backend, garante automaticamente na mesma transação a existência de um Termo
 * de Acordo com status {@code EMITIDO}. Caso não haja proposta efetiva aceita
 * ou dados essenciais válidos, a transição falha com rollback completo.
 */
@Service
public class ManifestacaoStatusService {

    public static final String STATUS_AGUARDANDO_ASSINATURA = "AGUARDANDO_ASSINATURA";

    private final ManifestacaoRepository manifestacaoRepository;
    private final TermoAcordoService termoAcordoService;

    public ManifestacaoStatusService(
            ManifestacaoRepository manifestacaoRepository,
            TermoAcordoService termoAcordoService
    ) {
        this.manifestacaoRepository = manifestacaoRepository;
        this.termoAcordoService = termoAcordoService;
    }

    @Transactional
    public Manifestacao atualizarStatusPorId(Integer idManifestacao, String novoStatus) {
        Manifestacao manifestacao = manifestacaoRepository.findById(idManifestacao)
                .orElseThrow(() -> new TermoAcordoException(
                        HttpStatus.NOT_FOUND,
                        "Manifestação não encontrada."
                ));
        return atualizarStatus(manifestacao, novoStatus, null);
    }

    @Transactional
    public Manifestacao atualizarStatus(Manifestacao manifestacao, String novoStatus) {
        return atualizarStatus(manifestacao, novoStatus, null);
    }

    @Transactional
    public Manifestacao atualizarStatus(
            Manifestacao manifestacao,
            String novoStatus,
            Proposta_solucao propostaEfetivaOpcional
    ) {
        if (manifestacao == null) {
            throw new TermoAcordoException(
                    HttpStatus.BAD_REQUEST,
                    "Manifestação obrigatória para atualização de status."
            );
        }

        if (novoStatus == null || novoStatus.isBlank()) {
            throw new TermoAcordoException(
                    HttpStatus.BAD_REQUEST,
                    "O novo status da manifestação é obrigatório."
            );
        }

        String statusDestino = novoStatus.trim();
        String statusAnterior = manifestacao.getStatus() != null
                ? manifestacao.getStatus().trim()
                : null;

        boolean entrandoEmAguardandoAssinatura =
                STATUS_AGUARDANDO_ASSINATURA.equalsIgnoreCase(statusDestino)
                        && !STATUS_AGUARDANDO_ASSINATURA.equalsIgnoreCase(statusAnterior);

        manifestacao.setStatus(statusDestino);
        Manifestacao salva = manifestacaoRepository.save(manifestacao);
        Manifestacao manifestacaoPersistida = salva != null ? salva : manifestacao;

        if (entrandoEmAguardandoAssinatura) {
            termoAcordoService.garantirTermoEmitidoParaTransicaoAguardandoAssinatura(
                    manifestacaoPersistida,
                    propostaEfetivaOpcional
            );
        }

        return manifestacaoPersistida;
    }
}
