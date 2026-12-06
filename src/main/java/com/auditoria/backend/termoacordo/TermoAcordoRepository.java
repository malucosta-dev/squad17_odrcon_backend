package com.auditoria.backend.termoacordo;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface TermoAcordoRepository extends JpaRepository<TermoAcordo, Integer> {

    List<TermoAcordo> findByIdManifestacaoOrderByIdPropostaAscVersaoDesc(Integer idManifestacao);

    List<TermoAcordo> findByIdManifestacaoAndIdPropostaOrderByVersaoDesc(
            Integer idManifestacao,
            Integer idProposta
    );

    boolean existsByIdPropostaAndStatusTermo(
            Integer idProposta,
            StatusTermoAcordo statusTermo
    );

    Optional<TermoAcordo> findFirstByIdPropostaOrderByVersaoDesc(Integer idProposta);

    Optional<TermoAcordo> findFirstByIdPropostaAndStatusTermoOrderByVersaoDesc(
            Integer idProposta,
            StatusTermoAcordo statusTermo
    );

    @Query("SELECT COALESCE(MAX(t.versao), 0) FROM TermoAcordo t WHERE t.idProposta = :idProposta")
    Integer findMaxVersaoByIdProposta(@Param("idProposta") Integer idProposta);

    /**
     * Adquire lock pessimista na proposta vinculada para serializar o cálculo
     * da próxima versão diante da constraint UNIQUE (id_proposta, versao).
     */
    @Query(
            value = """
                    SELECT id_proposta
                    FROM public.proposta_solucao
                    WHERE id_proposta = :idProposta
                      AND id_manifestacao = :idManifestacao
                    FOR UPDATE
                    """,
            nativeQuery = true
    )
    Optional<Integer> travarPropostaParaVersionamento(
            @Param("idProposta") Integer idProposta,
            @Param("idManifestacao") Integer idManifestacao
    );
}
