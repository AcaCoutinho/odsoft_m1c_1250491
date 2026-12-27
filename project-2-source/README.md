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
| `users-init`, `library-init` | Criam o esquema e os dados de exemplo uma vez e terminam. `deploy.sh` só atualiza as instâncias depois |
| `users`, `library` (as instâncias) | Só validam o esquema. As instâncias de um serviço partilham a base de dados; as da biblioteca partilham também o volume das fotografias |
| `gateway` | Distribui os pedidos pelas instâncias saudáveis e repete os que não chegaram a nenhuma. A biblioteca também chama os utilizadores através dele |

Se uma instância parar, a outra continua a responder. O Swarm cria outra para a substituir.

Nos dois serviços, `/actuator/health` indica a saúde e `/api/public/environment` o commit da imagem em execução.

## Correr

Requer Docker em modo Swarm, Maven e JDK 21 (o Lombok do projeto não compila com JDK 25).

```bash
mvn -f lms-authnusers/pom.xml clean verify
```

```bash
mvn -f psoft-project-2024-g1/pom.xml clean verify
```

Na primeira vez, ativar o Swarm nesta máquina e criar os segredos do ambiente:

```bash
docker swarm init
```

```bash
./env.sh dev secrets
```

Construir as imagens e implantar, primeiro os utilizadores:

```bash
docker build --build-arg GIT_COMMIT=$(git rev-parse HEAD) -t lms-users:$(git rev-parse --short=12 HEAD) lms-authnusers
```

```bash
docker build --build-arg GIT_COMMIT=$(git rev-parse HEAD) -t lms-library:$(git rev-parse --short=12 HEAD) psoft-project-2024-g1
```

```bash
./deploy.sh dev users lms-users:$(git rev-parse --short=12 HEAD) $(git rev-parse HEAD)
```

```bash
./deploy.sh dev library lms-library:$(git rev-parse --short=12 HEAD) $(git rev-parse HEAD)
```

| Recurso (dev) | URL |
|---|---|
| Login | `POST http://localhost:8184/api/public/login` |
| Swagger UI, utilizadores | http://localhost:8184/swagger-ui |
| Swagger UI, biblioteca | http://localhost:8180/swagger-ui |

O token vem no header `Authorization` da resposta ao login. Contas de exemplo: `maria@gmail.com` (bibliotecária) e `manuel@gmail.com` (leitor). A password de todas é o `BOOTSTRAP_PASSWORD` em `environments/dev.secrets`.

`./env.sh dev down` para os serviços e mantém os dados. Para os apagar também, **sem recuperação possível**, remover depois os volumes:

```bash
docker volume rm lms-dev_users_data lms-dev_library_db_data lms-dev_library_uploads
```

## Ambientes

Cada ambiente é uma stack do Docker Swarm (`lms-dev`, `lms-staging`, `lms-prod`). Os mesmos ficheiros, em [stack/](stack/), servem os três; `environments/<ambiente>.env` tem só o que muda.

| Ambiente | Biblioteca | Utilizadores | Instâncias por serviço |
|---|---|---|---|
| dev | 8180 | 8184 | 1 |
| staging | 8280 | 8284 | 2 |
| prod | 8380 | 8384 | 2 |

Podem correr todos na mesma máquina: cada um tem a sua rede, bases de dados, volumes, proxy e segredos. Um token emitido num ambiente é recusado nos outros. Cada instância Java está limitada a 1 CPU e 768 MB.

| Ficheiro de `stack/` | Conteúdo |
|---|---|
| `gateway.yml` | Proxy de entrada |
| `users-init.yml`, `library-init.yml` | Base de dados do serviço e o job que cria o esquema e os dados |
| `users.yml`, `library.yml` | Instâncias do serviço e política de atualização |

`deploy.sh` implanta um serviço sem tocar no outro. Em staging e prod, a versão nova passa primeiro por um [canary](#canary). Depois, o Swarm troca uma instância de cada vez e só para a antiga quando a nova está saudável. Ver o estado:

```bash
docker service ps lms-staging_library
```

Repor à mão a versão anterior:

```bash
docker service rollback lms-staging_library
```

O Swarm só guarda um estado anterior, e mudar o número de instâncias conta como um. Se o serviço foi escalado depois do deploy, este comando repõe só o número de instâncias: nesse caso, voltar a correr `deploy.sh` com a imagem anterior.

### Canary

Em staging e prod, `deploy.sh` arranca uma instância da versão nova (`library-canary` ou `users-canary`) ao lado da atual:

1. Testa-a sem lhe dar tráfego, com o header `X-Canary: true`.
2. Dá-lhe 10% dos pedidos e depois 50%. Em cada passo envia 300 pedidos, repete os smoke tests e mede os erros.
3. Se passar, atualiza as instâncias normais e retira o canary.

O canary é vigiado a cada segundo. Se deixar de estar saudável, falhar os smoke tests ou responder com 5xx a mais de 1% dos pedidos, todos os pedidos voltam logo à versão atual, que não chegou a ser alterada, e o deploy falha.

Os passos definem-se em `CANARY_STEPS`, em `environments/<ambiente>.env`; vazio, não há canary (dev). A primeira versão de um ambiente e a repetição da mesma imagem também não o usam.

Pedir uma resposta ao canary, enquanto existir:

```bash
curl -H 'X-Canary: true' http://localhost:8280/api/public/environment
```

### Feature flag

Os livros relacionados (`GET /api/books/<isbn>/related`) já vão em cada deploy da biblioteca, mas só os vê quem a flag `related-books` deixar. Mudá-la não exige deploy nem reinício:

| Comando | Quem vê | A funcionalidade corre? |
|---|---|---|
| `./feature.sh prod off` (kill switch, e o estado inicial) | Ninguém | Não |
| `./feature.sh prod dark` (dark launch) | Ninguém | Sim, a cada livro consultado; o resultado é medido e deitado fora |
| `./feature.sh prod beta manuel@gmail.com` | Só os utilizadores indicados | Sim, para eles |
| `./feature.sh prod on` | Todos | Sim |

Quem não a vê recebe 404. Depois de mudar o estado, o script confirma-o com dois leitores de exemplo e falha se algum vir o que não deve.

```bash
./feature.sh staging
```

```bash
./feature.sh staging report 1h
```

O primeiro mostra o estado e quem o mudou; o segundo, os usos, os erros e os tempos por estado, somados em todas as instâncias. A flag também se muda pela API, em `/api/features/related-books`, com uma conta de bibliotecário.

No Jenkins, criar um job do tipo *Pipeline* (não *Multibranch*) para este repositório, branch `main`, com o *Script Path* `project-2-source/Jenkinsfile.feature`. A primeira execução só regista os parâmetros e mostra o estado; a partir daí, escolher o ambiente e o estado em *Build with Parameters*.

### Carga e escala

Só em staging. O que se mede e porquê está no [protocolo de medição](../docs/project-2/protocolo-medicao.md). O k6 corre num contentor, não é preciso instalá-lo.

Primeiro, medir quantos pedidos por segundo aguenta uma instância, e escrever o resultado em `environments/staging.env` (e em `prod.env`, para escalar prod):

```bash
./campaign.sh staging library capacity
```

Depois, as campanhas completas, ou um só ensaio:

```bash
./campaign.sh staging library load 3
```

```bash
./campaign.sh staging library elasticity 3
```

```bash
./load.sh staging library high
```

Falhas, atualização e rollback, com a carga normal a correr:

| Comando | O que provoca |
|---|---|
| `./campaign.sh staging library failure 3` | Uma instância que termina (`crash`), uma que deixa de responder (`hang`) e os utilizadores em baixo durante 1 minuto (`dependency`, só na biblioteca) |
| `./campaign.sh staging library update 3` | Uma versão nova, com canary |
| `./campaign.sh staging library rollback 3` | Uma versão que nunca fica saudável, sem canary (`health`), e uma que termina durante o canary (`canary`) |

As versões novas são criadas a partir da que está a correr, com o mesmo código, e ficam só nesta máquina. No fim, mesmo que a campanha seja interrompida, staging volta à versão e ao número de instâncias iniciais. `CASES="crash hang"` corre só esses casos.

Os resultados ficam em `load/results/`. Para os ver em tabela:

```bash
./campaign.sh staging library report
```

`scale.sh` ajusta o número de instâncias à procura, até ser parado:

```bash
./scale.sh staging library
```

De 10 em 10 segundos lê do proxy os pedidos por segundo e calcula as instâncias necessárias para nenhuma passar de 70% da sua capacidade, entre o número inicial e `MAX_REPLICAS`. Acrescenta logo; só retira ao fim de 6 verificações seguidas com instâncias a mais. Durante um deploy não faz nada, e o deploy repõe o número inicial: evitar implantar num pico.

No Jenkins, criar um job do tipo *Pipeline* com o *Script Path* `project-2-source/Jenkinsfile.load`. Guarda os resultados como artefactos do build.

A primeira carga acrescenta 5 000 livros a staging. O comando para os retirar está em [load/seed.sql](load/seed.sql).

### Segredos

`./env.sh <ambiente> secrets` gera as passwords das bases de dados, o par de chaves dos JWT e a password das contas de exemplo, em `environments/<ambiente>.secrets`. O ficheiro fica fora do git.

- As bases de dados guardam a password com que foram criadas: perder o ficheiro implica repô-la ou apagar os volumes. Por isso o comando nunca o substitui.
- No Jenkins, o ficheiro vem de uma credencial: `SECRETS_FILE=<caminho absoluto> ./deploy.sh ...`.
- `env.sh` cria-os como segredos do Swarm. Os contentores recebem-nos em `/run/secrets`, não em variáveis de ambiente.

## Pipelines

Cada serviço tem o seu `Jenkinsfile`, na pasta do serviço, e o seu job no Jenkins.

| Branch | O que corre |
|---|---|
| Todas | Build, análise estática, testes unitários, de integração e de contrato, cobertura, mutação, arquivo do jar |
| `dev` e `main` | O mesmo, mais a imagem publicada no registo (com o commit como tag) e o deploy em dev, por digest |
| `main` | O mesmo, mais o deploy da mesma imagem em staging e depois em prod: automático na biblioteca, com aprovação nos utilizadores |

Um gate de qualidade falhado deixa o build UNSTABLE e impede o deploy. Uma alteração num serviço não corre o pipeline do outro; uma alteração ao `gateway.yml`, aos ambientes ou aos scripts corre os dois.

Configurar o Jenkins:

1. A máquina precisa de JDK 21, Maven e Docker em modo Swarm, com o utilizador `jenkins` no grupo `docker`.
2. Plugins, os mesmos do Projeto 1: Warnings, Coverage, JUnit, Lockable Resources, Credentials Binding e Email Extension.
3. Para `dev`, `staging` e `prod`, gerar os segredos com `./env.sh <ambiente> secrets` e carregar `environments/<ambiente>.secrets` como credencial do tipo *Secret file*, com o ID `lms-<ambiente>-secrets`.
4. No GitHub, criar um *personal access token (classic)* só com o scope `write:packages`. Carregá-lo no Jenkins como credencial *Username with password*, com o ID `lms-registry`, o utilizador do GitHub e o token como password. Sem ela, os pipelines de `dev` e `main` falham na etapa Image.
5. Criar dois jobs *Multibranch Pipeline* para este repositório, com o *Script Path* `project-2-source/lms-authnusers/Jenkinsfile` e `project-2-source/psoft-project-2024-g1/Jenkinsfile`. Não duplicar o job do Projeto 1: a cópia arranca logo o pipeline antigo na `main`.
6. Na primeira vez, correr primeiro o dos utilizadores e aprovar a passagem a prod: os smoke tests da biblioteca fazem login nele, em cada ambiente.
7. O pedido de aprovação segue por email para quem lançou o build e para os autores dos commits. A variável `PROD_APPROVERS` do Jenkins acrescenta destinatários.

Os passos do deploy também correm à mão. `publish.sh` precisa do jar e de `docker login ghcr.io`, e imprime a referência a passar a `deploy.sh`:

```bash
./publish.sh users
```

```bash
./deploy.sh dev users lms-users:latest $(git rev-parse HEAD)
```

```bash
./smoke.sh dev library
```

Se o canary falhar, as instâncias atuais não são alteradas. Se, depois dele, uma instância nova não ficar saudável, o Swarm repõe a versão anterior. Se o commit estiver errado ou os smoke tests falharem, é `deploy.sh` que a repõe. Nos dois casos termina com erro.

### Passar uma máquina do Compose para o Swarm

Os volumes têm os mesmos nomes, por isso os dados mantêm-se. O ambiente fica parado entre o segundo passo e o deploy seguinte.

1. Ativar o Swarm, com o IP da máquina na rede local:

```bash
docker swarm init --advertise-addr <IP>
```

2. Parar cada ambiente antigo, sem `-v`. Fazê-lo antes de implantar: as duas versões usariam os mesmos volumes, e duas bases de dados no mesmo volume corrompem os dados:

```bash
docker compose -p lms-dev down
```

3. Correr o pipeline dos utilizadores e depois o da biblioteca.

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
