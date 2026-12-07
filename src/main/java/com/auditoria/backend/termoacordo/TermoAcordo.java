package com.auditoria.backend.termoacordo;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;

import java.time.OffsetDateTime;

@Entity
@Table(
        name = "termo_acordo",
        schema = "public",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_termo_proposta_versao",
                columnNames = {"id_proposta", "versao"}
        ),
        indexes = {
                @Index(name = "idx_termo_manifestacao", columnList = "id_manifestacao")
        }
)
public class TermoAcordo {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id_termo")
    private Integer idTermo;

    @Column(name = "id_proposta", nullable = false, updatable = false)
    private Integer idProposta;

    @Column(name = "id_manifestacao", nullable = false, updatable = false)
    private Integer idManifestacao;

    @Column(name = "id_anexo_pdf")
    private Integer idAnexoPdf;

    @Column(name = "versao", nullable = false, updatable = false)
    private Integer versao;

    @Column(name = "conteudo", nullable = false, columnDefinition = "text")
    private String conteudo;

    @Enumerated(EnumType.STRING)
    @Column(name = "status_termo", nullable = false, length = 20)
    private StatusTermoAcordo statusTermo = StatusTermoAcordo.RASCUNHO;

    // Datas gerenciadas por DEFAULT e pela trigger public.controlar_termo_acordo() no PostgreSQL.
    @Generated(event = EventType.INSERT)
    @Column(name = "criado_em", nullable = false, insertable = false, updatable = false)
    private OffsetDateTime criadoEm;

    @Generated(event = {EventType.INSERT, EventType.UPDATE})
    @Column(name = "atualizado_em", nullable = false, insertable = false, updatable = false)
    private OffsetDateTime atualizadoEm;

    @Generated(event = EventType.UPDATE)
    @Column(name = "emitido_em", insertable = false, updatable = false)
    private OffsetDateTime emitidoEm;

    @Generated(event = EventType.UPDATE)
    @Column(name = "cancelado_em", insertable = false, updatable = false)
    private OffsetDateTime canceladoEm;

    protected TermoAcordo() {
    }

    public TermoAcordo(
            Integer idProposta,
            Integer idManifestacao,
            Integer versao,
            String conteudo
    ) {
        this.idProposta = idProposta;
        this.idManifestacao = idManifestacao;
        this.versao = versao;
        this.conteudo = conteudo;
        this.statusTermo = StatusTermoAcordo.RASCUNHO;
    }

    // Construtor auxiliar package-private para testes unitários isolados.
    TermoAcordo(
            Integer idTermo,
            Integer idProposta,
            Integer idManifestacao,
            Integer idAnexoPdf,
            Integer versao,
            String conteudo,
            StatusTermoAcordo statusTermo,
            OffsetDateTime criadoEm,
            OffsetDateTime atualizadoEm,
            OffsetDateTime emitidoEm,
            OffsetDateTime canceladoEm
    ) {
        this.idTermo = idTermo;
        this.idProposta = idProposta;
        this.idManifestacao = idManifestacao;
        this.idAnexoPdf = idAnexoPdf;
        this.versao = versao;
        this.conteudo = conteudo;
        this.statusTermo = statusTermo;
        this.criadoEm = criadoEm;
        this.atualizadoEm = atualizadoEm;
        this.emitidoEm = emitidoEm;
        this.canceladoEm = canceladoEm;
    }

    public Integer getIdTermo() {
        return idTermo;
    }

    public Integer getIdProposta() {
        return idProposta;
    }

    public Integer getIdManifestacao() {
        return idManifestacao;
    }

    public Integer getIdAnexoPdf() {
        return idAnexoPdf;
    }

    public Integer getVersao() {
        return versao;
    }

    public String getConteudo() {
        return conteudo;
    }

    public StatusTermoAcordo getStatusTermo() {
        return statusTermo;
    }

    public OffsetDateTime getCriadoEm() {
        return criadoEm;
    }

    public OffsetDateTime getAtualizadoEm() {
        return atualizadoEm;
    }

    public OffsetDateTime getEmitidoEm() {
        return emitidoEm;
    }

    public OffsetDateTime getCanceladoEm() {
        return canceladoEm;
    }

    public void atualizarConteudoRascunho(String novoConteudo) {
        if (this.statusTermo != StatusTermoAcordo.RASCUNHO) {
            throw new IllegalStateException(
                    "Apenas termos em RASCUNHO podem ter o conteúdo alterado."
            );
        }
        this.conteudo = novoConteudo;
    }

    public void emitir() {
        if (this.statusTermo != StatusTermoAcordo.RASCUNHO) {
            throw new IllegalStateException(
                    "Apenas termos em RASCUNHO podem ser emitidos."
            );
        }
        this.statusTermo = StatusTermoAcordo.EMITIDO;
    }

    public void cancelar() {
        if (this.statusTermo == StatusTermoAcordo.CANCELADO) {
            throw new IllegalStateException(
                    "O termo de acordo já está cancelado."
            );
        }
        this.statusTermo = StatusTermoAcordo.CANCELADO;
    }

    public void vincularAnexoPdf(Integer idAnexoPdf) {
        if (this.statusTermo != StatusTermoAcordo.EMITIDO) {
            throw new IllegalStateException(
                    "Apenas termos emitidos podem receber o PDF assinado."
            );
        }
        if (this.idAnexoPdf != null) {
            throw new IllegalStateException(
                    "O PDF assinado deste termo já foi enviado e não pode ser substituído."
            );
        }
        this.idAnexoPdf = idAnexoPdf;
    }
}
