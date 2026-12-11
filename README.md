Projeto Java Spring - ODRCON - Squad 17

## Configuração local e variáveis de ambiente

Crie um arquivo `.env` na raiz deste repositório (ele já está ignorado no `.gitignore`) e preencha as variáveis abaixo **sem aspas**, pois o arquivo é carregado no formato `.properties`:

```properties
DB_HOST=<hostname-do-postgres-no-neon>
DB_USERNAME=<usuario-do-banco>
DB_PASSWORD=<senha-do-banco>
GEMINI_API_KEY=<sua-chave-gemini-opcional>
```

> **Atenção:** não coloque senhas, usuários ou chaves reais no `README.md` nem faça commit do `.env`. Compartilhe as credenciais com o mentor por um canal privado.

Observações sobre as variáveis:
- Em `DB_HOST`, informe apenas o hostname, sem `https://`, porta ou caminho (o Spring monta `jdbc:postgresql://${DB_HOST}:5432/neondb?sslmode=require`).
- `GEMINI_API_KEY` é opcional e usada na integração com o Gemini para sugestão de reformulação de reclamações.
- Variáveis de ambiente definidas no sistema operacional têm prioridade sobre o `.env`.
- O banco precisa estar acessível e com o esquema atualizado (ver scripts em `database/scripts/`, incluindo `2026-12-04_criar_who5_avaliacao.sql`), pois o Hibernate usa `ddl-auto=validate`.

## Execução local

Inicie o servidor a partir da raiz do projeto:

```powershell
mvn spring-boot:run
```

O servidor sobe na porta `8080` com o perfil `dev` ativo por padrão.

## Regras resumidas de acesso e perfis

- **Autenticação:** feita em `/api/auth/login` com `email`, `senha` e `idEmpresa`.
- **Multiempresa:** reclamações (`GET /api/reclamacao/admin`) e avaliações WHO-5 (`POST /api/who5/avaliacoes`) são isoladas por `id_empresa`. Um administrador só enxerga registros da mesma empresa da sua conta.
- **Perfis:**
  - `CLIENTE`: registra reclamações (`/api/reclamacao`) e consulta as próprias (`/api/reclamacao/minhas`).
  - `COLABORADOR`: além de registrar e acompanhar suas reclamações (`/api/reclamacao/minhas`), envia avaliações WHO-5 (`/api/who5/avaliacoes`).
  - `ADMIN` e `RESPONSAVEL`: gerenciam reclamações da empresa (`/api/reclamacao/admin`, propostas e termos de acordo) e visualizam o dashboard.

Consulte também o `README.md` do repositório frontend para o passo a passo completo de navegação na interface.
