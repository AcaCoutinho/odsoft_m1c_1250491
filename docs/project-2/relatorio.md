# Projeto 2: relatório

Cada serviço da biblioteca é testado, implantado e lançado sozinho, por um pipeline Jenkins próprio. Uma versão nova passa por dev e staging, chega a prod através de um canary e é retirada automaticamente se falhar. Uma feature flag decide, em separado, quem vê uma funcionalidade nova.

**Estado em 2026-12-27: esqueleto.** O texto e os números existentes vêm de verificações já feitas. O que falta está em listas `- [ ]`, com o nome do ficheiro a guardar em `docs/project-2/evidencias/`. Para ver tudo o que falta:

```bash
grep -n -e '- \[ \]' -e '_por ' docs/project-2/relatorio.md
```

**Grupo:** um estudante (1250491).

| Documento | Conteúdo |
|---|---|
| [implementacao.md](implementacao.md) | Decisões e código em detalhe |
| [protocolo-medicao.md](protocolo-medicao.md) | O que se mede, como e com que critérios |
| [README](../../project-2-source/README.md) | Comandos |

## Resumo

"Mac" indica uma falha provocada ou uma medição feita num Mac, fora do servidor de avaliação (`illu`).

| # | Subcritério | Peso | Provado em `illu` | Só no Mac | Falta |
|---|---|---:|---|---|---|
| [1.1](#11-análise-estática) | Análise estática | 0,17% | Corre nos dois pipelines | | Regras versionadas; falha do gate |
| [1.2](#12-testes-unitários) | Testes unitários | 0,17% | Corre nos dois pipelines | | Falha de uma asserção |
| [1.3](#13-testes-de-mutação) | Mutação | 0,17% | Corre nos dois pipelines | | Análise dos sobreviventes |
| [1.4](#14-contratos) | Contratos | 6% | Verificação compatível nos três ambientes | Incompatibilidades | Bloqueio no Jenkins |
| [1.5](#15-imagem-versionada) | Imagem versionada | 3,5% | Commit visível na versão em execução | | Log do build; tamanho |
| [2.1](#21-ambiente-como-código) | Ambiente como código | 14% | Três ambientes a correr | Destruição e recriação | Repetir em `illu` |
| [2.2](#22-registo-de-imagens) | Registo de imagens | 6% | Versões implantadas pelos pipelines que publicam | Falhas do registo | Logs de push e pull, digest |
| [3.1](#31-deploy-automático-do-serviço-a) | Deploy automático de A | 3% | Chega a prod sem aprovação | Falhas e reposição | Falha em `illu` |
| [3.2](#32-deploy-do-serviço-b-com-aprovação) | Deploy de B com aprovação | 7,5% | Notificação, aprovação e rejeição | | Expiração, não testada |
| [3.3](#33-servidor-docker-remoto) | Servidor remoto | 7,5% | Seis endereços acessíveis | | Capturas |
| [3.4](#34-testes-de-carga) | Testes de carga | 9% | | Scripts testados | Todas as campanhas |
| [3.5](#35-escala-por-script) | Escala por script | 6% | | Scripts testados | Capacidade e nova medição |
| [3.6](#36-smoke-tests) | Smoke tests | 1,5% | Passam em dev e staging | Falhas | Falha em `illu` |
| [3.7](#37-health-checks) | Health checks | 1,5% | Estado saudável em prod | Estado não saudável | Estado não saudável em prod |
| [3.8](#38-canary) | Canary | 9% | Promoção, 0 falhas | Revogação | Recuperação em `illu` |
| [4.1](#41-exposição-gradual) | Exposição gradual | 9% | 0 falhas em 2 416 pedidos por porta | | Dados em bruto |
| [4.2](#42-revogação-automática) | Revogação automática | 13,5% | | Cinco falhas provocadas | Demonstrar em `illu` |
| [4.3](#43-dark-launch-e-kill-switch) | Dark launch e kill switch | 9% | Versão com a flag em prod | Todos os estados | Percorrer os estados em prod |
| [4.4](#44-release-beta) | Release beta | 13,5% | | Inclusão e exclusão | Usar em prod e interpretar |

## Requisitos

| Requisito do enunciado | Resposta | Secção |
|---|---|---|
| NFR 1: mais 25% de desempenho em alta procura | Mais instâncias; _por medir_ em `illu` | [3.4](#34-testes-de-carga) |
| NFR 2: usar os recursos com parcimónia | `scale.sh` aumenta e reduz; _por medir_ em `illu` | [3.5](#35-escala-por-script) |
| NFR 3: implantar e lançar sem interrupção | Canary e troca gradual | [3.8](#38-canary), [4.1](#41-exposição-gradual) |
| NFR 4: implantar cada serviço sozinho | Um pipeline por serviço; contratos | [1.4](#14-contratos), [3.1](#31-deploy-automático-do-serviço-a) |
| NFR 5: dev, staging e prod | Três stacks de Swarm | [2.1](#21-ambiente-como-código) |
| NFR 6: rollback automático se o health check falhar | Política do Swarm | [3.7](#37-health-checks) |
| NFR 7: continuidade em atualizações e falhas parciais | Campanhas `failure`, `update` e `rollback` | [Continuidade](#continuidade-em-falhas-e-atualizações) |
| Duas instâncias em staging e outras duas em prod | 2 réplicas por serviço em cada um | [2.1](#21-ambiente-como-código) |
| Notificação com link para aceitar ou rejeitar, no serviço A | Implementada no serviço B, como pede a grelha | [Questões em aberto](#questões-em-aberto) |

## 1. Integração contínua

### 1.1 Análise estática

PMD e SpotBugs correm em paralelo com os testes nos dois pipelines. Um problema acima da base deixa o build `UNSTABLE`, e um build `UNSTABLE` não é implantado. As regras do PMD estão em `pmd.xml`, em cada serviço.

| Serviço | PMD | SpotBugs |
|---|---:|---:|
| Biblioteca | 58 | 188 |
| Utilizadores | 23 | 45 |

Valores do Jenkins em 2027-01-01, iguais em todos os builds anteriores, que servem de base.

**Defeito encontrado ao testar o gate:** até 2027-01-01 contavam-se só os problemas "novos" (`NEW`). O Jenkins não tinha um build de referência, por isso via sempre zero, e uma variável por usar passou e foi implantada em dev ([1.1-gate-que-nao-funcionava.log](evidencias/1.1-gate-que-nao-funcionava.log)). O gate passou a limitar o total.

| Decisão | Alternativa | Porquê | Custo |
|---|---|---|---|
| Limitar o total à base atual | Contar só os novos | Não depende de um build de referência; os antigos não bloqueiam | Corrigir um e acrescentar outro passa; o limite tem de ser baixado à mão |
| Regras por defeito do plugin, copiadas para o repositório | Todas as regras do PMD | Erros prováveis e código a mais; as de estilo e de métricas esconderiam esses | Não avaliam nomes nem complexidade |
| `UNSTABLE` em vez de `FAILURE` | Parar logo o build | Os relatórios são publicados na mesma | |

**Limite:** o SpotBugs usa as regras por defeito, que não estão no repositório.

- [x] Versionar as regras do PMD e justificar as escolhidas.
- [x] Build com um problema novo, `UNSTABLE` e sem deploy: `lms-library/dev` #18, com a mesma variável por usar, depois da correção. O PMD chegou a 59 e o SpotBugs a 189; não houve imagem publicada e dev manteve a versão anterior ([log](evidencias/1.1-gate-falhado.log)).
- [ ] Um falso positivo analisado: regra, código e decisão.

### 1.2 Testes unitários

| Serviço | Unitários | Integração e sistema | Linhas | Ramos |
|---|---:|---:|---:|---:|
| Biblioteca | 314 (5 ignorados) | 122 (4 ignorados) | 76% | 22% |
| Utilizadores | 44 (1 ignorado) | 30 (1 ignorado) | 64% | 19% |

- **Classes testadas:** por exemplo, `Title`, `Isbn`, `FeatureFlag` e `RelatedBooksService` na biblioteca; `User`, `Password` e `UserService` nos utilizadores.
- **Isolamento:** os colaboradores são substituídos por Mockito, sem Spring nem base de dados. Os testes que arrancam o Spring correm à parte, no Failsafe.
- **Ignorados:** documentam defeitos conhecidos, por corrigir.

**Limite:** a cobertura de ramos é baixa. Os mínimos do gate estão logo abaixo dos valores atuais, para impedir que desçam.

- [ ] Atualizar as contagens com o último build da `main`: `1.2-testes.png`.
- [x] Build com uma asserção falhada, sem deploy: `lms-users/dev` #16, em que as passwords de 8 caracteres passaram a ser recusadas ([log](evidencias/1.2-assercao-falhada.log)).

### 1.3 Testes de mutação

PIT corre nos dois pipelines, só com os testes unitários, porque repetir testes que arrancam o Spring para cada mutante demoraria demasiado.

| Serviço | Mutantes mortos | Mínimo do gate |
|---|---:|---:|
| Biblioteca | 15% | 14% |
| Utilizadores | 13% | 12% |

**Limite:** a mutação abrange todas as classes, incluindo controladores e configuração, que os testes unitários não exercitam. O valor global diz pouco sobre o domínio.

- [ ] Valor só das classes de domínio, e justificação do âmbito.
- [ ] Dois ou três sobreviventes analisados: relevante, equivalente ou não exercitado.
- [ ] Medição depois de melhorar um teste: `1.3-mutacao-antes.png` e `1.3-mutacao-depois.png`.

### 1.4 Contratos

A biblioteca (consumidor) declara com Pact o que usa dos utilizadores (fornecedor): 8 interações REST e o formato do token. `contracts.sh` bloqueia o deploy se a versão a implantar for incompatível com a do outro serviço **que está nesse ambiente**. Detalhe em [Contratos](implementacao.md#contratos).

| Incompatibilidade provocada (Mac) | Resultado |
|---|---|
| Utilizadores mudam `fullName` para `name` | Bloqueia: `missing the following keys: fullName` |
| Utilizadores tiram o id do `sub` do token | Bloqueia: `Expected 'ana@mail.pt' to match '\d+,.+'` |
| Biblioteca passa a exigir `role` | Bloqueia: `missing the following keys: role` |

| Decisão | Alternativa | Porquê | Custo |
|---|---|---|---|
| Contratos no git | Pact Broker | O commit é a versão; menos um serviço para manter | Só serve com os dois serviços no mesmo repositório |
| Verificar contra a versão implantada | Verificar contra a última | Prod pode ter uma versão antiga do outro serviço | Recompila o fornecedor em cada verificação |
| Declarar só os campos lidos | Declarar a resposta inteira | O fornecedor pode acrescentar campos | |

**Limite:** um contrato não garante o comportamento completo nem que as chaves dos tokens coincidem. Isso cabe aos smoke tests.

**Em `illu`, em 2027-01-01:**

- **Compatível:** `lms-library/main` #10 e `lms-users/main` #11 verificaram os três ambientes. Antes de staging e prod, os utilizadores `7009932` foram comparados com a biblioteca `1cf766f`, que era a versão lá implantada ([log](evidencias/1.4-contrato-compativel.log)).
- **Incompatível:** a biblioteca passou a exigir `email` no token. `lms-library/dev` #16 falhou com `missing the following keys: email`, antes do deploy, e dev manteve a versão anterior ([log](evidencias/1.4-contrato-incompativel.log)).

### 1.5 Imagem versionada

O pipeline constrói a imagem com o jar que passou nos testes. O commit fica na tag, numa label e em `GET /api/public/environment`.

| Decisão | Alternativa | Porquê |
|---|---|---|
| `eclipse-temurin:21-jre-alpine` | Imagem com JDK | Só o necessário para correr Java |
| Utilizador `app` | root | Limita os danos de uma falha |
| Copiar o jar testado | Compilar dentro da imagem | O que se implanta é o que se testou |
| Commit no fim do Dockerfile | No início | Não invalida as camadas anteriores |

**Limite:** a imagem base é indicada por uma tag, que pode mudar de conteúdo. Dois builds do mesmo commit podem não ser iguais; por isso o deploy usa o digest.

- [x] Log do build com tag e digest: [1.5-imagem.log](evidencias/1.5-imagem.log).
- [x] Tamanho: 439 MB descomprimida, nos dois serviços. A base com JRE tem 77 MB comprimidos e a equivalente com JDK (`21-jdk-alpine`) tem 186 MB: são menos 109 MB em cada download da base.

## 2. Ambiente e registo

### 2.1 Ambiente como código

Os três ambientes nascem dos mesmos ficheiros, em [stack/](../../project-2-source/stack/). Só mudam portas, nomes, réplicas e segredos, em [environments/](../../project-2-source/environments/).

| Ambiente | Biblioteca | Utilizadores | Instâncias por serviço |
|---|---:|---:|---:|
| dev | 8180 | 8184 | 1 |
| staging | 8280 | 8284 | 2 |
| prod | 8380 | 8384 | 2 |

| Verificação (Mac) | Resultado |
|---|---|
| Apagar e recriar staging, com os volumes (ainda em Compose) | 23 s; dev e prod sem alterações |
| Parar e recriar dev, em Swarm | 43 s; os dados mantêm-se |
| Token de um ambiente usado noutro | 401 |
| Segredos em `docker inspect` e nos logs | Nenhum encontrado |

| Decisão | Alternativa | Porquê | Custo |
|---|---|---|---|
| Docker Swarm | Compose | Atualiza sem interrupção, reverte e substitui instâncias | Mais conceitos; ignora a ordem de arranque |
| Uma máquina para tudo | Uma por ambiente | Aceite pelo docente | Se falhar, falha tudo, incluindo o Jenkins |
| Segredos do Swarm, em ficheiros | Variáveis de ambiente | As variáveis aparecem em `docker inspect` | Mudar um valor exige um deploy |

**Limites:** um só nó, uma instância de cada base de dados e do proxy. A chave da API Ninjas continua no git.

- [ ] Destruir e recriar staging em `illu`, com tempo e smoke tests: `2.1-recriar-staging.log`.
- [ ] Serviços, redes e volumes dos três ambientes: `2.1-servicos.txt`.

### 2.2 Registo de imagens

`publish.sh` publica no GitHub Container Registry, e o deploy usa o digest: `ghcr.io/acacoutinho/lms-<serviço>:<commit>@sha256:<digest>`. A mesma imagem passa por dev, staging e prod.

| Verificação (Mac, registo local) | Resultado |
|---|---|
| Publicar sem login | Falha |
| Publicar duas vezes o mesmo commit | Não reconstrói; o mesmo digest |
| Apagar as cópias locais e implantar | A imagem vem do registo; todas as instâncias usam o digest pedido |
| Digest que não existe | Falha antes de alterar o serviço |

| Decisão | Alternativa | Porquê | Custo |
|---|---|---|---|
| Deploy por digest | Só por tag | Uma tag pode mudar de conteúdo | Referências longas |
| Registo do GitHub | Registo próprio em `illu` | Não se perde com a máquina, nem exige manter TLS e contas | Sem o GitHub não há versões novas |
| Não reconstruir uma tag existente | Substituir | Um commit corresponde sempre à mesma imagem | É uma regra do script, não do registo |

- [x] Log do pipeline com login sem segredos, push, tag e digest: [2.2-publicar.log](evidencias/2.2-publicar.log).
- [ ] O mesmo digest no registo e nos três ambientes: `2.2-digests.txt`.

## 3. Deploy

### 3.1 Deploy automático do serviço A

A biblioteca segue de dev para staging e prod sem intervenção, se cada etapa passar.

| Build em `illu` | Resultado |
|---|---|
| `lms-library/main` #1 (`e000fc3`) | Chega a prod sem aprovação, em 5 min 50 s |
| `lms-library/main` #2 | Falha em staging, por restos do Compose; prod não é tentado |
| `lms-library/main` #3 (`19bf3df`) | Passa em 5 min 42 s |

O build #2 é uma falha real: a progressão parou e prod não mudou. [`deploy.sh`](implementacao.md#deploysh) confirma ainda a imagem, o commit de cada instância e os smoke tests, e repõe a versão anterior se algo falhar.

**Risco:** sem aprovação, um erro que os testes não apanhem chega a prod. O canary limita a parte dos pedidos afetada.

- [x] Log de uma promoção, da imagem até prod: `lms-library/main` #10. O build completo demorou 24 min 41 s, incluindo a espera pelos deploys dos utilizadores ([log](evidencias/3.1-promocao.log)).
- [ ] Versão que falha depois de implantada, e a reposição: `3.1-falha-reposicao.log`.

### 3.2 Deploy do serviço B com aprovação

Os utilizadores param antes de prod. O pipeline envia um email com o link para o serviço em staging e espera pela decisão durante um dia.

| Resposta | Comportamento configurado | Provado em `illu` |
|---|---|---|
| Aprovar | Implanta; o nome de quem aprovou fica no build | `lms-users/main` #11 e #12, entre outros |
| Rejeitar | Build `ABORTED`; prod não muda | `lms-users/main` #13 |
| Sem resposta | Igual, ao fim de um dia | Não testado: só configurado |

| Decisão | Alternativa | Porquê | Custo |
|---|---|---|---|
| `input` do Jenkins | Aprovação no GitHub | Fica no mesmo registo do deploy | Ocupa um executor enquanto espera |
| Esperar fora do `lock` | Dentro | Não bloqueia os deploys da biblioteca | |
| Expirar num dia | Esperar sempre | Uma versão esquecida não fica pendente | É preciso repetir o build |

**Limite:** o pipeline não restringe quem aprova (`submitter`).

- [x] Build à espera, com a versão nova em staging e a anterior em prod: `lms-users/main` #12 ([log](evidencias/3.2-espera.log)).
- [x] Email recebido, do mesmo build ([imagem](evidencias/3.2-email.png)). O prazo foi de 10 minutos só nesse dia, para os ensaios; o normal é um dia.
- [x] Rejeição: staging ficou com `1e88f94` e prod manteve `c8a8009` ([log](evidencias/3.2-rejeicao.log)).

### 3.3 Servidor Docker remoto

O destino é `illu`: Ubuntu 24.04, 8 núcleos, 15 GB, acessível por Tailscale. O Jenkins corre na mesma máquina.

Consulta feita de outra máquina em 2026-12-27, às 20:45, aos endereços `/actuator/health` e `/api/public/environment`:

| Ambiente | Biblioteca | Utilizadores | Saúde |
|---|---|---|---|
| dev | `1cf766f` | `1cf766f` | `UP` nos dois |
| staging | `b134bcd` | `b134bcd` | `UP` nos dois |
| prod | `b134bcd` | `b134bcd` | `UP` nos dois |

| Alternativa | Porque não |
|---|---|
| Uma VM por ambiente | Houve problemas técnicos com as VMs no Projeto 1; o docente aceitou uma máquina |
| Serviço na nuvem | Custo, e mais um acesso a gerir |

**Limites:** o tráfego não usa HTTPS, só está protegido pelo Tailscale. A máquina é um ponto único de falha.

- [ ] Serviços e instâncias em `illu`: `3.3-servicos.txt`.

### 3.4 Testes de carga

O perfil, os dados, as condições e os critérios foram escritos antes das campanhas, no [protocolo](protocolo-medicao.md). Um ensaio passa com p95 abaixo de 500 ms, menos de 1% de erros e menos de 1% de pedidos não enviados.

**Capacidade de uma instância** (P1), com 1 CPU:

| Serviço | Pedidos/s | Commit | O que limita |
|---|---:|---|---|
| Biblioteca | 300 | `1cf766f` | A 350, o CPU da instância (94% a 97% de um núcleo) e a base de dados, que passa de 109% para cerca de 230% |
| Utilizadores | 25 | `1cf766f` | O CPU da instância (cerca de 97%); a base de dados fica em 2% |

Medido em `illu` em 2027-01-01 (`lms-load` #3 e #4). A biblioteca falhou duas vezes a 350, e os utilizadores duas vezes a 37. **O valor dos utilizadores é marginal:** a 25 falhou no primeiro ensaio (p95 de 1 786 ms) e passou na repetição (110 ms).

**Pico** (P2), mediana de 3 repetições, com mínimo e máximo:

| Serviço | Instâncias | Pedidos/s servidos | Face a 2 | p95 | Erros |
|---|---:|---:|---:|---:|---:|
| Biblioteca | 2 | _por medir_ | | | |
| Biblioteca | 3 | _por medir_ | | | |
| Biblioteca | 4 | _por medir_ | | | |
| Utilizadores | 2 | _por medir_ | | | |
| Utilizadores | 3 | _por medir_ | | | |
| Utilizadores | 4 | _por medir_ | | | |

Os [ensaios no Mac](implementacao.md#resultados-no-mac) serviram para testar os scripts e não contam como resultado. Sugerem duas hipóteses a confirmar: nos utilizadores limita o custo do login; na biblioteca, a base de dados, por falta de um índice em `book_authors`.

- [ ] `capacity` nos dois serviços: `3.4-capacity/`.
- [ ] `load`, 3 repetições, nos dois serviços: `3.4-load/`.
- [ ] Interpretação: resposta aos 25%, gargalo, variabilidade e limites.

### 3.5 Escala por script

`scale.sh` lê os pedidos por segundo no proxy e calcula as instâncias a partir da capacidade medida:

`instâncias = arredondar para cima (pedidos por segundo / (capacidade × 70%))`, entre o número inicial e 4.

| Decisão | Alternativa | Porquê | Custo |
|---|---|---|---|
| Decidir pelos pedidos por segundo | CPU | O Java gasta muito CPU a arrancar, sem servir pedidos | Se a mistura de pedidos mudar, a capacidade deixa de servir |
| Margem de 30% | Usar a capacidade toda | Cobre o arranque da instância seguinte | Mais instâncias do que o mínimo |
| Subir logo, descer ao fim de 1 minuto | Igual nos dois sentidos | Faltar capacidade é pior do que sobrar | |
| Não escalar sem capacidade medida | Valor por defeito | Um valor inventado falhava em silêncio | Exige uma campanha antes |

**Elasticidade** (P3), mediana de 3 repetições:

| Serviço | Configuração | Instâncias antes, no pico e depois | Tempo até ficarem prontas | Instâncias em média | p95 | Erros |
|---|---|---|---:|---:|---:|---:|
| Biblioteca | `scale.sh` | _por medir_ | | | | |
| Biblioteca | 2 fixas | _por medir_ | | | | |
| Biblioteca | 4 fixas | _por medir_ | | | | |
| Utilizadores | `scale.sh` | _por medir_ | | | | |
| Utilizadores | 2 fixas | _por medir_ | | | | |
| Utilizadores | 4 fixas | _por medir_ | | | | |

**Limite:** o script reage, não prevê. No ensaio do Mac, um pico brusco falhou o critério de latência (p95 de 1 665 ms), porque a subida foi mais rápida do que o arranque das instâncias.

- [x] Capacidades de `illu` em `environments/*.env`, com commit.
- [ ] `elasticity`, 3 repetições, nos dois serviços: `3.5-elasticity/`.
- [ ] Interpretação: recursos poupados face a 4 fixas, e efeitos adversos.

### 3.6 Smoke tests

`smoke.sh` corre depois de cada deploy, através do proxy: saúde, API publicada, 401 sem token, login e 200 com token. Ao implantar os utilizadores, confirma também que a biblioteca aceita o token.

| Falha provocada (Mac) | Resultado |
|---|---|
| Utilizadores a assinar com outra chave | O smoke test falha; volta a versão anterior |
| Versão saudável que falha os smoke tests | `deploy.sh` reverte em 110 s |

**Âmbito reduzido:** um login e leituras, em poucos endereços. Um erro de lógica que responda 200 passa; cabe aos testes de integração e de sistema.

**Em `illu`, em 2027-01-01, com o commit `c8a8009`:**

- **Passou:** `lms-users/main` #12, em dev e em staging ([log](evidencias/3.6-smoke.log)).
- **Falhou:** uma configuração errada na stack desligou a descrição da API da biblioteca. O build, os testes e os health checks passaram. Os smoke tests receberam 404 em `/api-docs`, `lms-library/main` #11 falhou, dev voltou à versão anterior e staging não foi tocado ([log](evidencias/3.6-smoke-falhado.log)).

### 3.7 Health checks

Cada contentor consulta o seu `/actuator/health`, que inclui a ligação à base de dados. O Swarm só envia pedidos a instâncias saudáveis e substitui as outras.

| Parâmetro | Valor | Porquê |
|---|---:|---|
| `interval` | 10 s | Um intervalo menor deteta mais cedo, mas dá falsos alarmes em picos |
| `retries` | 3 | Uma falha isolada não retira a instância |
| `timeout` | 5 s | |
| `start-period` | 90 s | As falhas no arranque não contam |
| `start-interval` | 2 s | A instância entra ao serviço mais cedo |

| Falha provocada (Mac, com carga) | Deteção | Reposição | Pedidos falhados |
|---|---:|---:|---:|
| Instância termina | menos de 1 s | 13 s | 0 em 1 300 |
| Instância deixa de responder | 38 s | 94 s | 100 em 9 329 (1,07%) |
| Versão que nunca fica saudável | 114 s | 160 s, pelo rollback do Swarm | 0 em 16 000 |

**Não deteta:** erros de lógica com resposta 200, e lentidão abaixo dos 5 s. O rollback só atua durante a atualização. Se a base de dados falhar, todas as instâncias ficam não saudáveis.

- [ ] Instância não saudável em prod e a sua substituição: `3.7-nao-saudavel.log`.
- [ ] Rollback automático em prod, com a versão antes e depois: `3.7-rollback.log`.

### 3.8 Canary

Estratégia de rollout escolhida. Uma instância da versão nova passa os smoke tests sem tráfego, recebe 10% e depois 50% dos pedidos, e só então as instâncias atuais são trocadas, uma a uma. Detalhe em [Canary](implementacao.md#canary).

| Alternativa | Porque não |
|---|---|
| Blue/green | Duplica as instâncias, e um problema atinge todos os pedidos de uma vez |
| Só rolling update | A grelha só o aceita em grupos de três; não limita a parte dos pedidos afetada |

| | Prova |
|---|---|
| Promoção em `illu` | Commits `45d1952` e `1a06dbe`, em staging e prod; medições em [4.1](#41-exposição-gradual) |
| Recuperação | Provocada no Mac; casos em [4.2](#42-revogação-automática) |

**Riscos:** duas versões usam o mesmo esquema ao mesmo tempo, por isso só se podem fazer alterações compatíveis com a anterior. Revogar o canary não desfaz o esquema. É preciso memória para mais uma instância.

Promoção do commit `7009932`, em 2027-01-01 ([log](evidencias/3.8-promocao.log)). Nenhum erro em nenhum passo:

| Serviço e ambiente | Passo de 10%: canary / atual | Passo de 50%: canary / atual |
|---|---:|---:|
| Biblioteca, staging | 44 / 360 | 202 / 198 |
| Biblioteca, prod | 43 / 357 | 202 / 198 |
| Utilizadores, staging | 45 / 360 | 204 / 200 |
| Utilizadores, prod | 44 / 358 | 204 / 199 |

- [ ] Recuperação em `illu`: a mesma prova de [4.2](#42-revogação-automática).

### Continuidade em falhas e atualizações

Resposta a P4 e ao NFR 7, em staging e com a procura normal. Mediana de 3 repetições em `illu`:

| Serviço | Caso | Deteção | Reposição | Falhas durante | p95 antes e durante |
|---|---|---:|---:|---:|---:|
| Biblioteca | `crash`: uma instância termina | _por medir_ | | | |
| Biblioteca | `hang`: uma instância deixa de responder | _por medir_ | | | |
| Biblioteca | `dependency`: utilizadores em baixo 1 minuto | _por medir_ | | | |
| Biblioteca | `same`: atualização | _por medir_ | | | |
| Biblioteca | `health`: versão que nunca fica saudável | _por medir_ | | | |
| Biblioteca | `canary`: versão que avaria com tráfego | _por medir_ | | | |
| Utilizadores | `crash` | _por medir_ | | | |
| Utilizadores | `hang` | _por medir_ | | | |
| Utilizadores | `same` | _por medir_ | | | |
| Utilizadores | `health` | _por medir_ | | | |
| Utilizadores | `canary` | _por medir_ | | | |

- [ ] `failure`, `update` e `rollback`, 3 repetições, nos dois serviços: `3.x-continuidade/`.
- [ ] Interpretação, face aos critérios do protocolo.

## 4. Release

O deploy põe a versão a correr; a release decide quem a vê. Há dois controlos independentes:

| Controlo | Decide por | Serve para |
|---|---|---|
| Pesos do canary, no proxy | Pedido | Expor uma **versão** aos poucos e retirá-la |
| Feature flag, na base de dados | Utilizador | Mostrar ou esconder uma **funcionalidade**, sem deploy |

### 4.1 Exposição gradual

Lançamento do commit `1a06dbe` em `illu`, em 2026-12-26. Medido de outra máquina, das 19:33 às 19:53, com cerca de 2 pedidos por segundo a cada porta:

| Serviço | Primeira resposta da versão nova | Última da antiga | Falhas na medição toda |
|---|---|---|---:|
| Utilizadores, staging | 19:40:30 | 19:42:54 | 0 em 2 416 |
| Biblioteca, staging | 19:45:39 | 19:48:06 | 0 em 2 416 |
| Utilizadores, prod | 19:46:06 | 19:48:12 | 0 em 2 416 |
| Biblioteca, prod | 19:50:35 | 19:52:50 | 0 em 2 416 |

- **Progressão:** cada passo exige o canary saudável, os smoke tests a passar e no máximo 1% de respostas 5xx.
- **Partilha observada** no lançamento anterior (`45d1952`): 12% a 14% dos pedidos no minuto do passo de 10%, e 46% a 50% no do passo de 50%.
- **Problema encontrado:** esse lançamento perdeu 8 a 9 pedidos por porta, em cerca de 5 s, na troca do proxy. A correção foi confirmada no lançamento da tabela.

**Limites:** com 2 pedidos por segundo, uma interrupção de menos de meio segundo pode não ser vista. A exposição é por pedido: o mesmo utilizador pode alternar entre versões.

**Repetição com dados em bruto:** lançamento de `7009932`, em 2027-01-01, com cerca de 1,5 pedidos por segundo a cada porta, medidos de outra máquina ([4.1-exposicao.csv](evidencias/4.1-exposicao.csv)):

| Serviço | Primeira resposta da versão nova | Última da antiga | p95 antes, durante e depois | Falhas |
|---|---|---|---:|---:|
| Utilizadores, staging | 16:42:19 | 16:45:16 | 168, 131 e 175 ms | 0 em 3 658 |
| Biblioteca, staging | 16:47:56 | 16:50:54 | 158, 193 e 172 ms | 0 em 3 660 |
| Utilizadores, prod | 16:49:54 | 16:52:49 | 160, 176 e 174 ms | 0 em 3 660 |
| Biblioteca, prod | 16:55:21 | 16:58:20 | 170, 195 e 164 ms | 0 em 3 658 |

Horas em UTC. A latência inclui a rede entre as duas máquinas.

- [ ] Os mesmos valores com mais carga: caso `same` da campanha `update`.

### 4.2 Revogação automática

Enquanto a versão nova recebe pedidos, `deploy.sh` vigia-a a cada segundo. Se falhar, os pedidos voltam primeiro à versão atual, e só depois o canary é retirado e o build falha.

| Falha provocada (Mac) | Passo | Resultado |
|---|---:|---|
| Responde 500 a parte dos pedidos | 10% | Revogada; 6 erros em 161 pedidos ao canary |
| Responde 500 a tudo, com 100 pedidos/s | 10% | Revogada a meio do passo; 9 erros em 291 pedidos |
| Termina com tráfego, com 100 pedidos/s | 50% | Reposta em 5 s; 9 falhas em 10 593 pedidos (0,08%) |
| Deixa de responder | 10% | Detetada em cerca de 40 s e revogada |
| Nunca fica saudável | 0% | Nunca recebeu pedidos |

**Melhoria a partir das medições:** a saúde só era verificada no fim do passo. No caso em que a versão termina a 50%, a vigilância contínua baixou as falhas de 7,04% para 0,08% e a reposição de 151 s para 5 s.

| Decisão | Alternativa | Porquê |
|---|---|---|
| Revogar pelos pesos do proxy | `docker service rollback` | As instâncias atuais nunca saíram; basta apagar um ficheiro |
| | Feature flag | Só cobre funcionalidades com flag, não um erro da versão |
| Limite de 1% de erros; a meio do passo, só conta a partir de 100 pedidos | Qualquer erro | Com poucos pedidos, um erro isolado dava um falso alarme |

**Limites:** só conta respostas 5xx e smoke tests. Depois do deploy, uma versão que comece a falhar é revertida à mão. Se o script for morto com SIGKILL, o canary fica até ao deploy seguinte.

- [ ] Falha provocada em `illu`: causa, reação e build falhado: `4.2-revogacao.log`.
- [ ] Versão e pedidos antes, durante e depois, com 100% na versão segura no fim: `4.2-estado-final.csv`.
- [ ] Segunda execução, para mostrar que se repete: `4.2-revogacao-2.log`.

### 4.3 Dark launch e kill switch

A funcionalidade nova mostra livros relacionados (`GET /api/books/<isbn>/related`). Só lê dados, por isso desligá-la não deixa nada por corrigir. O estado está na base de dados e todas as instâncias o veem no pedido seguinte. Detalhe em [Release por feature flag](implementacao.md#11-release-por-feature-flag).

| Estado | Executa | Quem vê | Provado no Mac | Provado em prod |
|---|---|---|---|---|
| `off` (kill switch) | Não | Ninguém | 404 para os dois leitores | _por demonstrar_ |
| `dark` | Sim, com pedidos reais | Ninguém | 404 para os dois; 300 consultas geraram 300 execuções, sem erros | _por demonstrar_ |
| `beta` | Sim | Só a lista | 200 para o incluído, 404 para o outro | _por demonstrar_ |
| `on` | Sim | Todos | 200 para os dois | _por demonstrar_ |

Nenhuma instância foi reiniciada durante as mudanças.

| Risco | Controlo |
|---|---|
| Expor por engano | Sem estado definido, está desligada; responde 404 a quem não está incluído |
| Alguém mudar a flag | Só bibliotecários e administradores; o log guarda todas as mudanças |
| O dark launch atrasar os leitores | Corre noutra thread, com fila limitada; partilha ainda a base de dados |
| Flag esquecida | Há um procedimento para a [retirar](implementacao.md#retirar-a-flag) |

**Limite:** sem base de dados ou sem utilizadores, a flag não se consegue mudar.

- [ ] Job do Jenkins com `Jenkinsfile.feature`: `4.3-job.png`.
- [ ] `dark` em prod: 404 para o público e execuções no relatório: `4.3-dark.log`.
- [ ] Kill switch em prod: antes, depois, tempo e as mesmas instâncias: `4.3-kill-switch.log`.

### 4.4 Release beta

Estratégia de release escolhida: acesso beta, com a mesma flag.

| | Critério |
|---|---|
| Inclusão | Username na lista, dado pelo operador |
| Exclusão | Todos os outros, incluindo bibliotecários |
| Passar a `on` | Nenhum erro e p95 abaixo de 500 ms nos utilizadores beta, em pelo menos 100 usos |
| Voltar a `off` | Qualquer erro, ou p95 de 500 ms ou mais |

Os valores foram fixados em 2027-01-01, antes de medir em prod. Os 500 ms são o limite de latência do [protocolo](protocolo-medicao.md#2-cenários-e-pressupostos), ainda por confirmar com o Product Owner.

| Alternativa | Porque não |
|---|---|
| Gradual, por percentagem | Os pesos do proxy são por pedido: o mesmo leitor via e deixava de ver a funcionalidade |
| A/B | Não há utilizadores suficientes para concluir nada |

Resultados em prod, com `feature.sh prod report`:

| Estado | Resultado | Usos | Vazias | p50 | p95 |
|---|---|---:|---:|---:|---:|
| `DARK` | `ok` | _por medir_ | | | |
| `BETA` | `ok` | _por medir_ | | | |
| `BETA` | `hidden` | _por medir_ | | | |

**Enviesamento:** os utilizadores beta são escolhidos, não sorteados, e aqui são contas de exemplo. As métricas dizem se funciona e com que rapidez, não se é útil.

- [x] Definir valores para "tempos aceitáveis" antes de medir.
- [ ] Um incluído e um excluído em prod: `4.4-audiencia.log`.
- [ ] Relatório guardado antes do deploy seguinte, que apaga os logs: `4.4-relatorio.txt`.
- [ ] Interpretação e decisão: avançar, manter ou desligar.

## Limitações

A lista completa está em [implementacao.md](implementacao.md#10-limitações); as das medições, no [protocolo](protocolo-medicao.md#7-limitações). As que mais condicionam as conclusões:

- **Uma só máquina** aloja Jenkins, três ambientes, bases de dados e gerador de carga. As medições sofrem interferência, e não há tolerância à falha da máquina.
- **A deteção automática só existe durante o deploy.** Depois, só há substituição de instâncias.
- **As falhas de staging e prod foram, até agora, provocadas num Mac.**

## Questões em aberto

| Questão | Com quem | Solução atual |
|---|---|---|
| O enunciado pede a notificação com aprovação no serviço A; a grelha pede-a no B | Docente | Segue a grelha |
| Grupo de um estudante, quando o enunciado prevê 2 ou 3 | Docente | Uma estratégia de rollout e uma de release |
| Valor de Y, base dos 25%, e limites de latência, erros e recuperação | Product Owner | [Pressupostos do protocolo](protocolo-medicao.md#2-cenários-e-pressupostos) |

- [ ] Registar as respostas e a data.
- [x] Não há código nem medições partilhados com ARQSOFT.
