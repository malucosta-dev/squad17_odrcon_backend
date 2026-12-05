package com.auditoria.backend.avaliacao;

import jakarta.persistence.*;
import java.time.LocalDate;

@Entity
@Table(name = "who5_avaliacao", schema = "public")
public class Who5Avaliacao {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id_avaliacao")
    private Integer idAvaliacao;

    @Column(name = "id_empresa", nullable = false)
    private Integer idEmpresa;

    @Column(nullable = false)
    private Integer q1;

    @Column(nullable = false)
    private Integer q2;

    @Column(nullable = false)
    private Integer q3;

    @Column(nullable = false)
    private Integer q4;

    @Column(nullable = false)
    private Integer q5;

    @Column(name = "criado_em", nullable = false)
    private LocalDate criadoEm;

    protected Who5Avaliacao() {}

    public Who5Avaliacao(Integer idEmpresa, AvaliacaoDTO.Respostas r) {
        this.idEmpresa = idEmpresa;
        this.q1 = r.q1();
        this.q2 = r.q2();
        this.q3 = r.q3();
        this.q4 = r.q4();
        this.q5 = r.q5();
        this.criadoEm = LocalDate.now();
    }
}
