package com.auditoria.backend.manifestacao;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ManifestacaoRepository extends JpaRepository<Manifestacao, Integer> {

    Optional<Manifestacao> findByProtocoloUnico(String protocoloUnico);

    List<Manifestacao> findByIdSolicitanteAndIdEmpresaOrderByCriadoEmDesc(
            Integer idSolicitante, Integer idEmpresa); //<-- Lista as reclamacoes na area do cliente

    List<Manifestacao> findByIdEmpresaOrderByCriadoEmDesc(
            Integer idEmpresa); //<-- Lista todas as reclamações da empresa (uso admin)
}
