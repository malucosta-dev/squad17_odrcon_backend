package com.auditoria.backend.termoacordo;

import jakarta.validation.constraints.Size;

public record CriarVersaoTermoAcordoRequest(

        @Size(max = 20000, message = "O conteúdo do termo de acordo deve ter no máximo 20000 caracteres.")
        String conteudo

) {
    public CriarVersaoTermoAcordoRequest() {
        this(null);
    }
}
