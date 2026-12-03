package com.auditoria.backend.termoacordo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record AtualizarTermoAcordoRequest(

        @NotBlank(message = "O conteúdo do termo de acordo é obrigatório.")
        @Size(max = 20000, message = "O conteúdo do termo de acordo deve ter no máximo 20000 caracteres.")
        String conteudo

) {}
