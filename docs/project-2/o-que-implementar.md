# ODSOFT, Projeto 2: o que é preciso implementar

**Plano de trabalho, escrito em 2026-12-25.** As listas ficam como foram planeadas; o estado final de cada critério está no [relatório](relatorio.md#resumo).

**Entrega: 2027-01-03.** Avaliação individual, síncrona e presencial.

Fontes, todas em [`enunciado/`](enunciado/): enunciado do Projeto 2, C1 (objetivos e responsabilidades), C2 (ASR) e grelha de avaliação (folhas "Rubrica P2" e "Grelha P2"). O estado atual foi verificado no código em 2026-12-25, sem correr os serviços.

O texto distingue o que é **exigido** pelas fontes do que é **proposta** nossa. As ferramentas concretas (Swarm, Traefik, Pact, k6) são propostas; Maven e Jenkins são obrigatórios desde o Projeto 1.

**Decisões tomadas (2026-12-25):**

- Serviço **A** = biblioteca (`psoft-project-2024-g1`); serviço **B** = utilizadores (`lms-authnusers`).
- Grupo de um estudante: uma estratégia de rollout e uma de release.
- Servidor remoto: `illu`, acessível por Tailscale, com o Jenkins na porta 8080. O docente validou ter o Jenkins e os ambientes nesta máquina.

## 1. Resumo

O objetivo é que cada microserviço possa ser testado, implantado e lançado **de forma independente e sem downtime**, com provas medidas. Não se pede nova arquitetura.

É preciso construir:

1. Um pipeline Jenkins por serviço, com análise estática, testes, mutação, contratos e imagem publicada num registo.
2. Três ambientes (dev, staging, prod) definidos como código, num servidor Docker remoto, com pelo menos 2 instâncias de cada serviço em staging e em prod.
3. Deploy automático de um serviço e deploy com notificação e aprovação do outro, com health checks e rollback automático.
4. Controlo da release separado do deploy: exposição gradual, revogação automática, dark launch, kill switch e uma estratégia de release.
5. Campanhas automáticas de carga, elasticidade, falha, atualização e rollback, com protocolo de medição e resultados em bruto.

**Fora do âmbito de ODSOFT:** ADD, análise arquitetural, dividir em novos serviços e reengenharia API-led. São de ARQSOFT.

## 2. Onde estão os pontos

O peso global é o da secção multiplicado pelo peso relativo do subcritério. A soma dá 120%, com a nota limitada a 20: cada 5% vale 1 valor.

| # | Subcritério | Peso global |
|---|---|---:|
| 2.1 | Ambiente e alojamento como código | 14% |
| 4.2 | Revogação automática da release quando os testes falham | 13,5% |
| 4.4 | Estratégia de release por estudante (interno/beta, gradual ou A/B) | 13,5% |
| 3.4 | Testes de carga em staging | 9% |
| 3.8 | Estratégia de rollout por estudante (canary ou blue/green) | 9% |
| 4.1 | Exposição gradual sem interrupção observável | 9% |
| 4.3 | Dark launch e kill switch | 9% |
| 3.2 | Deploy do serviço B após notificação e aprovação manual | 7,5% |
| 3.3 | Deploy num servidor Docker remoto | 7,5% |
| 1.4 | Testes de contrato (consumidor e fornecedor) | 6% |
| 2.2 | Publicação da imagem num registo | 6% |
| 3.5 | Escalabilidade por scripts, com base nos testes de carga | 6% |
| 1.5 | Imagem de contentor versionada | 3,5% |
| 3.1 | Deploy automático do serviço A em produção | 3% |
| 3.6 | Smoke tests em dev e staging | 1,5% |
| 3.7 | Health checks em produção | 1,5% |
| 1.1, 1.2, 1.3 | Análise estática, testes unitários e mutação na CI | 0,17% cada |

- **Release (45%) e deploy (45%) dominam.** Análise estática, unitários e mutação valem 0,5% no total: reutilizar o Projeto 1 e não investir mais.
- **A avaliação não é compensatória:** é preciso ter a evidência e saber explicá-la.
- **Um padrão repete-se nos níveis altos da rubrica:** mostrar um caso de sucesso *e* uma falha provocada, de forma reproduzível, e discutir alternativas e limites.
- Um ganho de 25% não é condição para a nota (C1). Uma regressão ou um resultado inconclusivo é aceite se for bem reportado; um ensaio que não foi executado não é.

## 3. Ponto de partida

| Tema | Já existe | Falta |
|---|---|---|
| Serviços | `lms-authnusers` (contas, login, JWT) e `psoft-project-2024-g1` (biblioteca), ligados por REST | |
| Pipeline | Um Jenkinsfile por serviço, até prod, a correr em `illu`; gate de contratos | Mostrar em `illu` um contrato incompatível |
| Análise, cobertura e mutação | Plugins e gates nos dois serviços | |
| Testes | Unitários e de integração nos dois; de sistema só na biblioteca; de contrato entre os dois | |
| Imagens | Dockerfile, commit na imagem e tag igual ao commit, nos dois; publicação no registo e deploy por digest, nos pipelines | Primeira publicação a partir do Jenkins |
| Ambientes | dev, staging e prod definidos em `stack/` e `environments/`, em Docker Swarm, a correr em `illu` | Demonstrar em `illu` a destruição e recriação |
| Health check | `/actuator/health` e `HEALTHCHECK` nos dois serviços | Estado não saudável demonstrado em prod |
| Rollout | Canary em staging e prod, com revogação automática; primeira promoção em `illu` | Demonstrar a revogação em `illu` e guardar os logs |
| Rollback | O Swarm repõe a versão anterior se a nova não ficar saudável; `deploy.sh`, se falhar os smoke tests | Demonstrar em prod, em `illu` |
| Aprovação | Email e `input` no Projeto 1, com link para o Jenkins | Link para o serviço implantado; rejeição e expiração demonstradas |
| Release | Feature flag na biblioteca: dark launch, kill switch e beta, testados num Mac | Demonstrar em `illu` |
| Carga e escala | [Protocolo](protocolo-medicao.md), testes de carga, script de réplicas e campanhas, testados num Mac | Confirmar os pressupostos com o Product Owner; medir em `illu` |
| Falhas | Campanhas de falha parcial, atualização e rollback, testadas num Mac | Medir em `illu` |

### 2 instâncias por serviço

Feito nos dois serviços em 2026-12-26, em staging e prod:

- PostgreSQL em vez de H2 na biblioteca, com as queries a funcionar nos dois e as pesquisas a ignorar maiúsculas em ambos.
- Fotografias num volume partilhado; esquema e dados de exemplo criados uma só vez por `library-init` e `users-init`.
- Health check no contentor, commit na imagem e proxy Traefik a distribuir os pedidos, também os da biblioteca aos utilizadores.

Falta:

| Problema | Onde | Proposta |
|---|---|---|
| Os números de empréstimo e de leitor são calculados com "último + 1", o que permite colisões entre pedidos simultâneos | `LendingServiceImpl`, `ReaderServiceImpl` | Medir na campanha de carga; corrigir com uma sequência na base de dados se ocorrer |
| No rollout coexistem duas versões sobre o mesmo esquema | Alterações futuras | Só alterações de esquema compatíveis com a versão anterior; caso contrário o rollback falha |

### Ambientes

Definidos em 2026-12-26 e testados num Mac com os três a correr ao mesmo tempo; a correr em `illu` desde o mesmo dia. Portas, comandos e segredos no [README](../../project-2-source/README.md).

- Cada ambiente tem rede, bases de dados, volumes, proxy e segredos próprios; um token de um ambiente é recusado nos outros.
- Apagar staging com os volumes e recriá-lo demorou 23 s, sem afetar dev nem prod.
- Implantar só a biblioteca não reinicia os utilizadores.
- Memória dos três em repouso: cerca de 3,5 GB.

### Segredos no repositório

Cada ambiente gera as suas passwords e chaves JWT, fora do git. A chave privada JWT que continua versionada só é usada ao correr os serviços fora do Docker. A chave da API Ninjas continua versionada e em uso nos três ambientes: é preciso pedir uma nova e passá-la também como segredo.

## 4. O que implementar

### 4.1 Integração contínua (10%)

- [ ] Um Jenkinsfile por serviço, com jobs separados. Uma alteração num serviço não pode obrigar a implantar o outro.
- [ ] Análise estática, testes unitários (pelo menos 2 classes) e mutação em classes de domínio, nos dois serviços, com gates que bloqueiam o deploy.
- [x] **Contratos** (feito em 2026-12-26, a correr em `illu`). O consumidor é a biblioteca (`AuthServiceClient`) e o fornecedor é o serviço de utilizadores:

  | Interação | Casos a cobrir |
  |---|---|
  | `POST /api/public/register` | sucesso, 409 (username repetido), 400 (dados inválidos) |
  | `GET /api/users/me` | sucesso, 401 |
  | `PATCH /api/users/me` | sucesso, 409, 400 |

  - Testes do consumidor geram o contrato; o pipeline do fornecedor verifica-o.
  - A verificação bloqueia a progressão nos **dois** pipelines, contra as versões que estão no ambiente de destino.
  - Demonstrar uma incompatibilidade, por exemplo renomear `fullName` na resposta.
  - O formato do JWT (subject `id,username` e papéis) também é uma dependência entre serviços e merece um teste.
  - Feito com Pact, com os contratos no git e `contracts.sh` em vez do Pact Broker. Decisões em [implementacao.md](implementacao.md#contratos).
- [ ] Imagem construída no pipeline com tag ligada ao commit, nos dois serviços.

### 4.2 Ambiente como código e registo (20%)

- [ ] Dev, staging e prod criados a partir de ficheiros versionados: serviços, redes, volumes, parâmetros e segredos.
- [ ] Pelo menos 2 instâncias de cada serviço em prod e outras 2, separadas, em staging.
- [ ] Demonstrar que o ambiente se destrói e recria só com os ficheiros e um comando.
- [ ] Publicar cada imagem num registo, sem expor credenciais. Usar tags que não se reescrevem e implantar por digest. Código pronto em 2026-12-26 e testado com um registo local; falta correr em `illu`.
- [ ] Construir uma só vez: a mesma imagem passa por dev, staging e prod.

Os ambientes usam Docker Swarm desde 2026-12-26, com atualização gradual e rollback automático. Um único nó cumpre os requisitos, mas não tolera a falha da máquina: registar isso como limitação.

### 4.3 Deploy (45%)

- [ ] **Servidor Docker remoto.** Deploy feito pelo Jenkins, endpoint acessível de fora e verificação da versão em execução. O destino é `illu`, onde também corre o Jenkins (validado pelo docente). A porta 8080 está ocupada pelo Jenkins, por isso os ambientes usam outras.
- [ ] **Serviço A (biblioteca):** chega a produção automaticamente depois de passar as verificações.
- [ ] **Serviço B (utilizadores):** notificação, bloqueio até à aprovação e registo de quem decidiu. Demonstrar aprovação, rejeição e expiração.
- [ ] **Notificação** com link para o serviço implantado fora de produção, enviada a quem lançou o pipeline (ver a contradição na secção 6).
- [ ] **Smoke tests** em dev e staging: saúde, versão, login e um pedido autenticado à biblioteca. Demonstrar uma falha que bloqueia a progressão.
- [ ] **Health checks** em prod, com intervalos e limites justificados e um caso não saudável demonstrado.
- [ ] **Rollback automático** para a versão anterior quando a política de health check falha. Demonstrar com uma imagem defeituosa.
- [x] **Rollout:** uma estratégia, canary ou blue/green. Rolling update só conta em grupos de três. Canary a correr em `illu` desde 2026-12-26. Decisões em [implementacao.md](implementacao.md#canary).
- [ ] **Testes de carga em staging:** perfil, dados, critérios de aceitação, latência, débito e erros. Feitos em 2026-12-27 (`load.sh`, `campaign.sh`) e testados num Mac; falta correr em `illu`.
- [ ] **Escalabilidade por script** que decide o número de réplicas com base nas medições. Registar réplicas antes e depois e medir de novo. Tem de aumentar e também reduzir (NFR 2). Feito em 2026-12-27 (`scale.sh`) e testado num Mac; falta medir a capacidade em `illu`, sem a qual não escala.

### 4.4 Release (45%)

Deploy é pôr a versão a correr; release é expô-la aos utilizadores. Os dois têm de ser controlados em separado.

- [ ] **Exposição gradual**, por exemplo 10%, 50% e 100% do tráfego, com pedidos, erros e disponibilidade medidos antes, durante e depois. O canary já expõe 10%, 50% e 100% e mede cada passo; falta guardar as medições de antes e depois.
- [ ] **Revogação automática:** testes de validação correm durante a exposição e, se falharem, o tráfego volta à versão segura sem intervenção. Provocar uma falha e confirmar o estado final. Feito pelo canary e testado num Mac; falta demonstrar em `illu`.
- [ ] **Dark launch:** funcionalidade nova em produção, executada mas não visível ao público. Feito em 2026-12-27 e testado num Mac; falta demonstrar em `illu`.
- [ ] **Kill switch:** desligar essa funcionalidade sem novo deploy, com verificação antes e depois. Feito e testado num Mac; falta demonstrar em `illu`.
- [ ] **Estratégia de release:** uma, entre acesso interno/beta, gradual ou A/B (proposta: beta, com a feature flag), com critérios de inclusão e exclusão e métricas interpretadas. Escolhida a beta; testada num Mac, falta usá-la em `illu` e interpretar as métricas. Decisões em [implementacao.md](implementacao.md#11-release-por-feature-flag).

Proposta:

- Proxy (Traefik ou nginx) com pesos por versão. O mesmo mecanismo serve o canary, a exposição gradual e a revogação.
- Uma feature flag guardada na base de dados, para que todas as réplicas vejam a alteração sem reiniciar, com os estados desligada, dark, beta (lista de utilizadores) e ligada. O mesmo mecanismo serve o dark launch, o kill switch e o acesso beta.
- Aplicar a flag a uma pequena funcionalidade nova na biblioteca, só de leitura, para que desligá-la não deixe dados inconsistentes.

### 4.5 Cenários, protocolo e campanhas

Exigido por C1 e C2. Alimenta os critérios 3.4, 3.5, 3.7, 4.1 e 4.2.

- [ ] **Cenários de qualidade** acordados com o Product Owner, separando expectativas de negócio, condições do ensaio e escolhas de implementação.
- [x] **Protocolo de medição escrito antes das campanhas** ([protocolo-medicao.md](protocolo-medicao.md), 2026-12-27): versões e configurações comparadas, hardware, dados, aquecimento, duração, número de repetições, métricas, critérios e limitações.
- [ ] **Campanhas automáticas e repetíveis.** As cinco estão feitas (`campaign.sh`) e testadas num Mac; falta corrê-las em `illu`:

| Campanha | O que faz | O que mede |
|---|---|---|
| Carga | Compara a versão de base com a alterada, em carga normal e alta (>Y) | Débito, latência (p50, p95, p99), erros, CPU e memória |
| Elasticidade | Sobe e desce a carga | Réplicas, tempo de reação, recursos libertados |
| Falha parcial | Termina uma instância; pára o serviço de utilizadores, com âmbito e duração definidos | Continuidade, degradação, tempo de recuperação |
| Atualização | Faz o rollout com carga constante | Pedidos falhados e latência durante a transição |
| Rollback | Implanta uma versão que falha o health check | Tempo de deteção e de reposição, pedidos afetados |

- [ ] Guardar resultados em bruto, resumos e interpretação operacional, com commit e data.

Comportamento já documentado e útil para a falha parcial: sem o serviço de utilizadores, os utilizadores conhecidos continuam a usar a biblioteca, e os registos e alterações de conta respondem 503.

## 5. Fluxo proposto por serviço

```mermaid
flowchart LR
    A[Build, análise e testes] --> B[Contratos]
    B --> C[Imagem e registo]
    C --> D[Dev e smoke tests]
    D --> E[Staging, smoke e carga]
    E --> F{Serviço}
    F -->|A: biblioteca| H[Prod: canary]
    F -->|B: utilizadores| G[Notificação e aprovação]
    G --> H
    H --> I{Validação}
    I -->|Passa| J[Exposição a 100%]
    I -->|Falha| K[Revogação e rollback]
```

A campanha de carga completa não precisa de correr em cada push: uma versão curta serve de gate e a completa corre a pedido.

## 6. Dúvidas a esclarecer

**Com o docente, já:**

1. **O enunciado e a grelha contradizem-se sobre os serviços A e B.** O enunciado (1.4.2) pede a notificação com aceitação ou rejeição para o serviço **A**. A grelha pede deploy automático em produção para o **A** (3.1) e notificação com aprovação manual para o **B** (3.2).
   Proposta que cumpre os dois textos: A tem o gate com notificação na passagem de dev para staging e segue automaticamente de staging para prod; B tem o gate antes de prod.
2. Se o grupo de um estudante está aceite no Projeto 2. O enunciado indica 2, excecionalmente 3; só o Projeto 1 prevê grupos de 1, com diferenças nos objetivos.

**Com o Product Owner:**

3. Quanto vale Y e em que período ("alta procura")?
4. "Mais 25% de desempenho" refere-se a débito ou a latência, e face a que base?
5. Que operações são mais frequentes e quais são críticas?
6. Que taxa de erro e que tempo de recuperação são aceitáveis numa atualização e numa falha?
7. Quanto tempo pode demorar a reação a um pico, e qual é o limite de recursos?

**Infraestrutura:** o Jenkins em `illu:8080` responde (verificado em 2026-12-25). Em 2026-12-26 confirmou-se Docker 29.9.2, 8 núcleos, 12 GB de RAM disponíveis e 392 GB de disco livres, o que chega para os três ambientes. As portas 8080 (Jenkins), 8081 e 8082 (aplicações do Projeto 1) estão ocupadas. Falta confirmar:

- Que o avaliador consegue ver os endpoints: só são acessíveis dentro da rede Tailscale.
- Que a carga é gerada noutra máquina, para não competir por recursos com os serviços medidos.

## 7. Ordem de trabalho

| Passo | Entrega | Critérios | Depende de |
|---|---|---|---|
| 1 | Perguntas enviadas; Docker e recursos de `illu` confirmados | 3.3 | |
| 2 | 2 instâncias de cada serviço, com health check e commit na imagem (feito) | base de tudo | |
| 3 | Pipelines dos dois serviços (feitos, a correr em `illu`), imagens no registo | 1.1, 1.2, 1.3, 1.5, 2.2 | 2 |
| 4 | dev, staging e prod no servidor remoto (feito); smoke tests e health checks | 2.1, 3.3, 3.6, 3.7 | 1, 3 |
| 5 | Deploy automático de A, aprovação de B, rollback automático | 3.1, 3.2 | 4 |
| 6 | Contratos e gates nos dois pipelines (feito) | 1.4 | 3 |
| 7 | Proxy com pesos, canary, exposição gradual e revogação (feito) | 3.8, 4.1, 4.2 | 4 |
| 8 | Feature flag: dark launch, kill switch e beta (feito) | 4.3, 4.4 | 4 |
| 9 | Protocolo, campanhas e script de escala (feitos) | 3.4, 3.5 | 4, 7 |
| 10 | [Relatório](relatorio.md) (feito) e ensaio da demonstração | todos | todos |

Se faltar tempo, cortar primeiro nas melhorias aos critérios 1.1 a 1.3. Não cortar os passos 7 e 8, que valem 54% em conjunto.

## 8. O que entregar

Lista de C1, com as provas pedidas na rubrica:

- [ ] Pipelines e configuração da infraestrutura, versionados.
- [ ] Contratos do consumidor e verificação do fornecedor, com um caso incompatível.
- [ ] Cenários acordados com o PO e protocolo de medição.
- [ ] Definição das campanhas, resultados em bruto, resumos e interpretação.
- [ ] Logs ou capturas dos casos de sucesso e de falha: gate, rejeição, expiração, health check, rollback, revogação e kill switch.
- [ ] Decisões, alternativas e limitações, no formato do relatório do Projeto 1.
- [ ] Se houver código ou medições partilhados com ARQSOFT, versões e autoria identificadas.

A segunda avaliação do Projeto 1, opcional, tem a mesma data de entrega.
