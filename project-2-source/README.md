# ODSOFT 2026-2027 — Projeto 2

Dois serviços independentes, cada um com a sua base de dados.

| Pasta | Serviço | Responsável por | Porta (dev) | Base de dados |
|---|---|---|---|---|
| `lms-authnusers/` | Utilizadores | Contas, passwords, papéis, login e emissão do JWT | 8184 | PostgreSQL |
| `psoft-project-2024-g1/` | Biblioteca | Livros, autores, géneros, leitores e empréstimos | 8180 | PostgreSQL (H2 em memória fora do Docker) |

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

## Duas instâncias por serviço

Em staging e prod, cada serviço corre em 2 instâncias, atrás de um proxy (`gateway`, Traefik).

| Serviço | Função |
|---|---|
| `users-init`, `library-init` | Criam o esquema e os dados de exemplo uma vez e terminam. As instâncias só arrancam depois |
| `users`, `library` (as instâncias) | Só validam o esquema. As instâncias de um serviço partilham a base de dados; as da biblioteca partilham também o volume das fotografias |
| `gateway` | Distribui os pedidos pelas instâncias saudáveis e repete noutra os que não chegaram a nenhuma. A biblioteca também chama os utilizadores através dele |

Se uma instância parar, a outra continua a responder. Podem perder-se os poucos pedidos que estavam em curso nesse momento.

Nos dois serviços, `/actuator/health` indica a saúde e `/api/public/environment` o commit da imagem em execução.

## Correr

Requer Docker, Maven e JDK 21 (o Lombok do projeto não compila com JDK 25).

```bash
mvn -f lms-authnusers/pom.xml clean verify
```

```bash
mvn -f psoft-project-2024-g1/pom.xml clean verify
```

Na primeira vez, criar os segredos do ambiente:

```bash
./env.sh dev secrets
```

Construir as imagens e arrancar:

```bash
GIT_COMMIT=$(git rev-parse HEAD) ./env.sh dev up -d --build
```

Sem `GIT_COMMIT`, a imagem fica com o commit `local`.

| Recurso (dev) | URL |
|---|---|
| Login | `POST http://localhost:8184/api/public/login` |
| Swagger UI, utilizadores | http://localhost:8184/swagger-ui |
| Swagger UI, biblioteca | http://localhost:8180/swagger-ui |

O token vem no header `Authorization` da resposta ao login. Contas de exemplo: `maria@gmail.com` (bibliotecária) e `manuel@gmail.com` (leitor). A password de todas é o `BOOTSTRAP_PASSWORD` em `environments/dev.secrets`.

`./env.sh dev down` para os serviços e mantém os dados; `./env.sh dev down -v` apaga também os dados.

## Ambientes

O mesmo `docker-compose.yml` serve os três ambientes. `environments/<ambiente>.env` tem só o que muda.

| Ambiente | Biblioteca | Utilizadores | Instâncias por serviço |
|---|---|---|---|
| dev | 8180 | 8184 | 1 |
| staging | 8280 | 8284 | 2 |
| prod | 8380 | 8384 | 2 |

Podem correr todos na mesma máquina: cada um tem a sua rede, bases de dados, volumes, proxy e segredos. Um token emitido num ambiente é recusado nos outros. Cada instância Java está limitada a 768 MB.

`./env.sh <ambiente> <argumentos>` corre o `docker compose` nesse ambiente. Em staging e prod usa-se a imagem já construída e testada, nunca uma nova:

```bash
LIBRARY_IMAGE=lms-library:latest USERS_IMAGE=lms-users:latest ./env.sh staging up -d --no-build
```

Para implantar só um serviço, indica-se o nome no fim (`library` ou `users`). O outro não é reiniciado. As instâncias do serviço implantado ainda são substituídas sem coordenação, por isso pode haver uma interrupção.

### Segredos

`./env.sh <ambiente> secrets` gera as passwords das bases de dados, o par de chaves dos JWT e a password das contas de exemplo, em `environments/<ambiente>.secrets`. O ficheiro fica fora do git.

- As bases de dados guardam a password com que foram criadas: perder o ficheiro implica repô-la ou apagar os volumes. Por isso o comando nunca o substitui.
- No Jenkins, o ficheiro vem de uma credencial: `SECRETS_FILE=<caminho absoluto> ./env.sh prod up -d --no-build`.
- Os contentores recebem os segredos em `/run/secrets`, não em variáveis de ambiente.

## Pipelines

Cada serviço tem o seu `Jenkinsfile`, na pasta do serviço, e o seu job no Jenkins.

| Branch | O que corre |
|---|---|
| Todas | Build, análise estática, testes unitários, de integração e de contrato, cobertura, mutação, arquivo do jar |
| `dev` e `main` | O mesmo, mais a imagem (com o commit como tag) e o deploy em dev |
| `main` | O mesmo, mais o deploy da mesma imagem em staging e depois em prod: automático na biblioteca, com aprovação nos utilizadores |

Um gate de qualidade falhado deixa o build UNSTABLE e impede o deploy. Uma alteração num serviço não corre o pipeline do outro; uma alteração ao Compose, aos ambientes ou aos scripts corre os dois.

Configurar o Jenkins:

1. A máquina precisa de JDK 21, Maven, Docker e Compose, com o utilizador `jenkins` no grupo `docker`.
2. Plugins, os mesmos do Projeto 1: Warnings, Coverage, JUnit, Lockable Resources, Credentials Binding e Email Extension.
3. Para `dev`, `staging` e `prod`, gerar os segredos com `./env.sh <ambiente> secrets` e carregar `environments/<ambiente>.secrets` como credencial do tipo *Secret file*, com o ID `lms-<ambiente>-secrets`.
4. Criar dois jobs *Multibranch Pipeline* para este repositório, com o *Script Path* `project-2-source/lms-authnusers/Jenkinsfile` e `project-2-source/psoft-project-2024-g1/Jenkinsfile`. Não duplicar o job do Projeto 1: a cópia arranca logo o pipeline antigo na `main`.
5. Na primeira vez, correr primeiro o dos utilizadores e aprovar a passagem a prod: os smoke tests da biblioteca fazem login nele, em cada ambiente.
6. O pedido de aprovação segue por email para quem lançou o build e para os autores dos commits. A variável `PROD_APPROVERS` do Jenkins acrescenta destinatários.

Os passos do deploy também correm à mão:

```bash
./deploy.sh dev users lms-users:latest $(git rev-parse HEAD)
```

```bash
./smoke.sh dev library
```

`deploy.sh` troca só o serviço indicado, confirma a saúde e o commit de cada instância e corre os smoke tests. Se algo falhar, repõe a imagem anterior e termina com erro.

## Contratos

A biblioteca é o consumidor e os utilizadores o fornecedor. Os contratos (Pact) estão em [contracts/](contracts/) e são gerados pelos testes da biblioteca: não se editam à mão.

Quando a biblioteca passa a precisar de outra coisa, mudar o teste, gerar os contratos e incluí-los no commit:

```bash
mvn -f psoft-project-2024-g1/pom.xml verify -Dtest=None -Dsurefire.failIfNoSpecifiedTests=false -Dit.test='*ContractIntegrationTest'
```

Verificar os utilizadores contra os contratos:

```bash
mvn -f lms-authnusers/pom.xml verify -Dtest=None -Dsurefire.failIfNoSpecifiedTests=false -Dit.test='*ContractIntegrationTest'
```

Antes de cada deploy, os pipelines correm `contracts.sh`, que compara o commit atual com a versão do outro serviço em execução nesse ambiente:

```bash
./contracts.sh dev library
```

- **Primeira vez:** os utilizadores têm de chegar primeiro a cada ambiente. Até lá, o pipeline da biblioteca falha com `deploy the users service first`; depois, repete-se o build.
- **Mudança incompatível:** fazê-la em passos, com um deploy entre eles. Os utilizadores aceitam o formato antigo e o novo, a biblioteca passa ao novo, os utilizadores retiram o antigo.

## Testar a biblioteca em PostgreSQL

Os testes usam H2. As queries também têm de funcionar em PostgreSQL, por isso os testes de integração podem correr contra uma base de dados descartável:

```bash
docker run -d --rm --name lms-pgtest -e POSTGRES_PASSWORD=test -p 127.0.0.1:55432:5432 postgres:16-alpine
```

```bash
SPRING_DATASOURCE_URL=jdbc:postgresql://127.0.0.1:55432/postgres SPRING_DATASOURCE_USERNAME=postgres SPRING_DATASOURCE_PASSWORD=test \
SPRING_DATASOURCE_DRIVERCLASSNAME=org.postgresql.Driver SPRING_JPA_DATABASE_PLATFORM=org.hibernate.dialect.PostgreSQLDialect \
SPRING_JPA_HIBERNATE_DDL_AUTO=create SPRING_TEST_DATABASE_REPLACE=NONE \
mvn -f psoft-project-2024-g1/pom.xml clean verify -Dit.test='!*SystemTest'
```

```bash
docker stop lms-pgtest
```

Os testes de sistema ficam de fora porque fixam uma base de dados H2 própria.
