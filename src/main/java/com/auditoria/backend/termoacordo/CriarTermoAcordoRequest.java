package com.auditoria.backend.termoacordo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record CriarTermoAcordoRequest(

        @NotNull(message = "O identificador da manifestação é obrigatório.")
        @Positive(message = "O identificador da manifestação deve ser positivo.")
        Integer idManifestacao,

        @NotNull(message = "O identificador da proposta de solução é obrigatório.")
        @Positive(message = "O identificador da proposta de solução deve ser positivo.")
        Integer idProposta,

        @NotBlank(message = "O conteúdo do termo de acordo é obrigatório.")
        @Size(max = 20000, message = "O conteúdo do termo de acordo deve ter no máximo 20000 caracteres.")
        String conteudo

) {}
