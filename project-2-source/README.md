# ODSOFT 2026-2027 — Projeto 2

Dois serviços independentes, cada um com a sua base de dados.

| Pasta | Serviço | Responsável por | Porta | Base de dados |
|---|---|---|---|---|
| `lms-authnusers/` | Utilizadores | Contas, passwords, papéis, login e emissão do JWT | 8084 | PostgreSQL |
| `psoft-project-2024-g1/` | Biblioteca | Livros, autores, géneros, leitores e empréstimos | 8080 | H2 em ficheiro |

## Como comunicam

O cliente faz login no serviço de utilizadores e usa o token recebido nos pedidos à biblioteca.

| Quando | Pedido da biblioteca ao serviço de utilizadores |
|---|---|
| Registo de leitor (`POST /api/readers`) | `POST /api/public/register` |
| Leitor muda username, password ou nome (`PATCH /api/readers`) | `PATCH /api/users/me`, com o token do leitor |
| Primeiro pedido autenticado de um utilizador que a biblioteca ainda não conhece | `GET /api/users/me`, com o token do utilizador |

- A biblioteca valida os tokens só com a chave pública. A chave privada existe apenas no serviço de utilizadores.
- A biblioteca guarda uma cópia do id, username e nome de cada conta, nunca a password.
- Com o serviço de utilizadores em baixo, os utilizadores já conhecidos continuam a usar a biblioteca. Registos e alterações de conta respondem 503.
- O endereço do serviço de utilizadores define-se em `AUTH_SERVICE_URL` (por defeito `http://localhost:8084`).

## Correr

Requer Docker, Maven e JDK 21 (o Lombok do projeto não compila com JDK 25).

```bash
mvn -f lms-authnusers/pom.xml clean verify
```

```bash
mvn -f psoft-project-2024-g1/pom.xml clean verify
```

```bash
docker compose up -d --build
```

| Recurso | URL |
|---|---|
| Login | `POST http://localhost:8084/api/public/login` |
| Swagger UI, utilizadores | http://localhost:8084/swagger-ui |
| Swagger UI, biblioteca | http://localhost:8080/swagger-ui |

O token vem no header `Authorization` da resposta ao login. Utilizadores de exemplo: `maria@gmail.com` / `Mariaroberta!123` (bibliotecária) e `manuel@gmail.com` / `Manuelino123!` (leitor).

`docker compose down` para os serviços e mantém os dados; `docker compose down -v` apaga também os dados.
