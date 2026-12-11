package com.auditoria.backend.avaliacao;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

public record AvaliacaoDTO(
    @NotNull(message = "Dados da avaliacao sao obrigatorios.") @Valid Avaliacao avaliacao
) {
    public record Avaliacao(
        @NotNull(message = "Respostas sao obrigatorias.") @Valid Respostas respostas,
        String preenchidaEm
    ) {}

    public record Respostas(
        @NotNull @Min(0) @Max(5) Integer q1,
        @NotNull @Min(0) @Max(5) Integer q2,
        @NotNull @Min(0) @Max(5) Integer q3,
        @NotNull @Min(0) @Max(5) Integer q4,
        @NotNull @Min(0) @Max(5) Integer q5
    ) {}
}
