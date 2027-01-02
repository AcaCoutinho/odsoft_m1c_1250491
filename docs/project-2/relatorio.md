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
| [1.1](#11-análise-estática) | Análise estática | 0,17% | Regras versionadas; o gate bloqueia um problema novo | | |
| [1.2](#12-testes-unitários) | Testes unitários | 0,17% | Uma asserção falhada para o build | | |
| [1.3](#13-testes-de-mutação) | Mutação | 0,17% | 85% e 60% dos mutantes do domínio; sobreviventes analisados | | |
| [1.4](#14-contratos) | Contratos | 6% | Compatível nos três ambientes; incompatível bloqueado | Outras incompatibilidades | |
| [1.5](#15-imagem-versionada) | Imagem versionada | 3,5% | Tag, digest e tamanho | | |
| [2.1](#21-ambiente-como-código) | Ambiente como código | 14% | Três ambientes a correr | Destruição e recriação | Repetir em `illu` |
| [2.2](#22-registo-de-imagens) | Registo de imagens | 6% | O digest publicado é o que corre | Falhas do registo | |
| [3.1](#31-deploy-automático-do-serviço-a) | Deploy automático de A | 3% | Chega a prod sem aprovação; falha em dev reposta | | |
| [3.2](#32-deploy-do-serviço-b-com-aprovação) | Deploy de B com aprovação | 7,5% | Notificação, aprovação e rejeição | | Expiração, não testada |
| [3.3](#33-servidor-docker-remoto) | Servidor remoto | 7,5% | Seis endereços acessíveis | | |
| [3.4](#34-testes-de-carga) | Testes de carga | 9% | Três campanhas; cumpre nos utilizadores, não na biblioteca | | Base de dados da biblioteca |
| [3.5](#35-escala-por-script) | Escala por script | 6% | Sobe e desce; menos 22% de recursos nos utilizadores | | Sem efeito na biblioteca |
| [3.6](#36-smoke-tests) | Smoke tests | 1,5% | Passam, e travam uma promoção | Outras falhas | |
| [3.7](#37-health-checks) | Health checks | 1,5% | Instância bloqueada substituída e rollback automático, em prod | Instância que termina | |
| [3.8](#38-canary) | Canary | 9% | Promoção e recuperação | Outras falhas | |
| [4.1](#41-exposição-gradual) | Exposição gradual | 9% | 0 falhas em 14 636 pedidos, com dados em bruto | | |
| [4.2](#42-revogação-automática) | Revogação automática | 13,5% | 6 revogações em 6, com carga | Outras falhas | |
| [4.3](#43-dark-launch-e-kill-switch) | Dark launch e kill switch | 9% | Versão com a flag em prod | Todos os estados | Percorrer os estados em prod |
| [4.4](#44-release-beta) | Release beta | 13,5% | | Inclusão e exclusão | Usar em prod e interpretar |

## Requisitos

| Requisito do enunciado | Resposta | Secção |
|---|---|---|
| NFR 1: mais 25% de desempenho em alta procura | Utilizadores: mais 50% com 3 instâncias. Biblioteca: não cumpre, limitada pela base de dados | [3.4](#34-testes-de-carga) |
| NFR 2: usar os recursos com parcimónia | `scale.sh` aumenta e reduz: menos 22% de instâncias nos utilizadores | [3.5](#35-escala-por-script) |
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
- [x] Falso positivo analisado: o PMD (`UnusedLocalVariable`) acusa `Password passwordCheck = new Password(password)`, em `User.setPassword`, nos utilizadores. A variável não é lida, mas o construtor valida a password e lança uma exceção se for fraca. Apagar a linha retirava a validação, por isso fica, e conta para a base de 23.

### 1.2 Testes unitários

| Serviço | Unitários | Integração e sistema | Linhas | Ramos |
|---|---:|---:|---:|---:|
| Biblioteca | 314 (5 ignorados) | 122 (4 ignorados) | 77% | 23% |
| Utilizadores | 44 (1 ignorado) | 30 (1 ignorado) | 65% | 20% |

Valores de `lms-library/main` #12 e `lms-users/main` #13, de 2027-01-01.

- **Classes testadas:** por exemplo, `Title`, `Isbn`, `FeatureFlag` e `RelatedBooksService` na biblioteca; `User`, `Password` e `UserService` nos utilizadores.
- **Isolamento:** os colaboradores são substituídos por Mockito, sem Spring nem base de dados. Os testes que arrancam o Spring correm à parte, no Failsafe.
- **Ignorados:** documentam defeitos conhecidos, por corrigir.

**Limite:** a cobertura de ramos é baixa. Os mínimos do gate estão logo abaixo dos valores atuais, para impedir que desçam.

- [x] Build com uma asserção falhada, sem deploy: `lms-users/dev` #16, em que as passwords de 8 caracteres passaram a ser recusadas ([log](evidencias/1.2-assercao-falhada.log)).

### 1.3 Testes de mutação

PIT corre nos dois pipelines, só com os testes unitários, porque repetir testes que arrancam o Spring para cada mutante demoraria demasiado.

| Serviço | Todas as classes | Mínimo do gate | Só o domínio (`*.model`) |
|---|---:|---:|---:|
| Biblioteca | 16% (451 de 2 889) | 14% | 85% (232 de 274) |
| Utilizadores | 13% (73 de 551) | 12% | 60% (39 de 65) |

**Âmbito:** a mutação abrange todas as classes, incluindo controladores, código gerado e configuração, que os testes unitários não exercitam: 2 387 dos 2 438 mutantes vivos da biblioteca não têm cobertura unitária. O valor do domínio, onde estão as regras de negócio, é o que mede estes testes. O gate fica no global, para não descer.

**Sobreviventes analisados** ([dados](evidencias/1.3-mutacao.txt)):

| Mutante | Classificação | Decisão |
|---|---|---|
| `Lending`, linha 166: trocar a condição que guarda o comentário | Relevante: nenhum teste via se o comentário ficava guardado | Teste novo, `ensureCommentaryIsKeptWhenReturned` |
| `Lending`, linhas 144 e 145: retirar `setDaysUntilReturn()` e `setDaysOverdue()` do construtor | Equivalente: os getters voltam a calcular os valores | Nenhum teste o pode matar |
| `Role`, linha 34 (utilizadores): `equals` e `hashCode` | Código gerado pelo Lombok | Não se testa |

Com o teste novo, `Lending` passou de 26 para 27 mutantes mortos em 31, e só restam os dois equivalentes e dois sem cobertura.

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
- [x] Serviços, redes, volumes e nomes dos segredos dos três ambientes: [2.1-servicos.txt](evidencias/2.1-servicos.txt).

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
- [x] O digest publicado é o que corre em todas as instâncias ([2.2-digests.txt](evidencias/2.2-digests.txt)). Na biblioteca é o mesmo nos três ambientes. Nos utilizadores, prod tem a versão anterior, porque a nova foi [rejeitada](#32-deploy-do-serviço-b-com-aprovação).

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
- [x] Versão que falha depois de implantada, e a reposição: `lms-library/main` #11, em dev, com a mesma prova dos [smoke tests](#36-smoke-tests).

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

Consulta feita de outra máquina em 2027-01-02, aos endereços `/actuator/health` e `/api/public/environment` ([3.3-servicos.txt](evidencias/3.3-servicos.txt)):

| Ambiente | Biblioteca | Utilizadores | Saúde |
|---|---|---|---|
| dev | `1e88f94` | `1e88f94` | `UP` nos dois |
| staging | `1e88f94` | `1e88f94` | `UP` nos dois |
| prod | `1e88f94` | `c8a8009` | `UP` nos dois |

| Alternativa | Porque não |
|---|---|
| Uma VM por ambiente | Houve problemas técnicos com as VMs no Projeto 1; o docente aceitou uma máquina |
| Serviço na nuvem | Custo, e mais um acesso a gerir |

**Limites:** o tráfego não usa HTTPS, só está protegido pelo Tailscale. A máquina é um ponto único de falha.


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
| Biblioteca | 2 | 508 (98 a 509) | | 2 664 ms (2 662 a 6 392) | 0,00% (0,00 a 77,66) |
| Biblioteca | 3 | 439 (335 a 498) | −14% | 4 317 ms (3 237 a 6 232) | 0,37% (0,00 a 0,70) |
| Biblioteca | 4 | 415 (405 a 486) | −18% | 4 630 ms (3 862 a 5 770) | 0,01% (0,00 a 0,03) |
| Utilizadores | 2 | 49,9 (45,2 a 53,0) | | 3 421 ms (3 268 a 4 071) | 0,00% |
| Utilizadores | 3 | 75,0 (75,0 a 75,0) | +50% | 102 ms (95 a 115) | 0,00% |
| Utilizadores | 4 | 75,0 (75,0 a 75,0) | +50% | 91 ms (91 a 92) | 0,00% |

Medido em `illu` em 2027-01-02 (`lms-load` #11 e #12). O pico foi de 900 pedidos/s na biblioteca e 75 nos utilizadores. "Servidos" só conta respostas com sucesso. Dados em bruto em [3.4-capacity](evidencias/3.4-capacity) e [3.4-load](evidencias/3.4-load).

**Resposta a P2:**

- **Utilizadores: sim.** Com 3 instâncias servem o pico todo, mais 50% do que com 2, e os intervalos não se sobrepõem. A quarta não acrescenta débito. O CPU da instância é o limite, por causa do login: a base de dados fica em 3%.
- **Biblioteca: não.** Nenhuma configuração serve os 900 pedidos/s, e mais instâncias não melhoram. A base de dados, que é só uma, chega a gastar 3,6 dos 8 núcleos. Na segunda repetição, com as instâncias já quentes, cada uma usou 78% de um CPU com 2 instâncias e 45% com 4: o que falta não são instâncias.

**Causa na biblioteca:** a tabela `book_authors` não tem nenhum índice. Cada consulta aos autores de um livro percorre as 5 014 linhas: em staging, desde que a base foi criada, 24 milhões de leituras completas e 120 mil milhões de linhas.

**Variabilidade:** a primeira repetição com 2 instâncias teve 77,66% de erros. Começou com as instâncias acabadas de arrancar, ainda lentas. Com a sobrecarga, os health checks falharam, o Swarm reiniciou as duas e quase todos os pedidos falharam durante perto de 2 minutos. O ensaio conta, porque é um risco real: o health check não distingue uma instância avariada de uma sobrecarregada.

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
| Biblioteca | `scale.sh` | 2, 3 e 2 | 70 s | 2,2 | 3 166 ms (3 114 a 3 243) | 0,31% |
| Biblioteca | 2 fixas | 2 | | 2 | 2 574 ms (2 563 a 2 577) | 0,00% |
| Biblioteca | 4 fixas | 4 | | 4 | 5 024 ms (4 178 a 5 290) | 0,02% |
| Utilizadores | `scale.sh` | 2, 4 e 2 | 30 s (30 a 40) | 3,1 | 128 ms (110 a 772) | 0,00% (0,00 a 0,09) |
| Utilizadores | 2 fixas | 2 | | 2 | 2 699 ms (2 452 a 2 749) | 0,00% |
| Utilizadores | 4 fixas | 4 | | 4 | 91 ms (91 a 91) | 0,00% |

Medido em `illu` em 2027-01-02 (`lms-load` #13 e #14, [dados](evidencias/3.5-elasticity)).

**Resposta a P3:**

- **Utilizadores: sim.** O número de instâncias subiu de 2 para 4 no pico e voltou a 2. Serviu o mesmo que 4 fixas, com 3,1 instâncias em média: menos 22% de recursos. Cumpriu os critérios em 2 de 3 repetições; na primeira, o p95 foi de 772 ms, porque a procura subiu mais depressa do que o arranque.
- **Biblioteca: o mecanismo funciona, mas não resolve.** Subiu para 3 e voltou a 2, sem melhorar nada, porque o limite é a base de dados. A instância nova, ainda lenta, até piorou o p95 face a 2 fixas.

**Limite:** o script reage, não prevê. No ensaio do Mac, um pico brusco falhou o critério de latência (p95 de 1 665 ms), porque a subida foi mais rápida do que o arranque das instâncias.

- [x] Capacidades de `illu` em `environments/*.env`, com commit.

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

**Em prod, em 2027-01-02:**

- [x] Instância da biblioteca bloqueada com SIGSTOP: dada como não saudável ao fim de 37 s e substituída aos 113 s. Falharam 16 de 731 pedidos, todos antes da deteção; a partir daí, nenhum ([log](evidencias/3.7-nao-saudavel.log)).
- [x] Versão que nunca fica saudável, dada ao Swarm sem canary: o rollback começou aos 308 s e acabou aos 353 s, com a versão anterior (`1e88f94`) e 2 instâncias saudáveis. Falharam 0 de 1 918 pedidos, porque uma instância só é trocada quando a nova está saudável ([log](evidencias/3.7-rollback.log)).

### 3.8 Canary

Estratégia de rollout escolhida. Uma instância da versão nova passa os smoke tests sem tráfego, recebe 10% e depois 50% dos pedidos, e só então as instâncias atuais são trocadas, uma a uma. Detalhe em [Canary](implementacao.md#canary).

| Alternativa | Porque não |
|---|---|
| Blue/green | Duplica as instâncias, e um problema atinge todos os pedidos de uma vez |
| Só rolling update | A grelha só o aceita em grupos de três; não limita a parte dos pedidos afetada |

| | Prova |
|---|---|
| Promoção em `illu` | Commits `45d1952` e `1a06dbe`, em staging e prod; medições em [4.1](#41-exposição-gradual) |
| Recuperação em `illu` | 6 em 6 revogações automáticas, com carga; [4.2](#42-revogação-automática) |

**Riscos:** duas versões usam o mesmo esquema ao mesmo tempo, por isso só se podem fazer alterações compatíveis com a anterior. Revogar o canary não desfaz o esquema. É preciso memória para mais uma instância.

Promoção do commit `7009932`, em 2027-01-01 ([log](evidencias/3.8-promocao.log)). Nenhum erro em nenhum passo:

| Serviço e ambiente | Passo de 10%: canary / atual | Passo de 50%: canary / atual |
|---|---:|---:|
| Biblioteca, staging | 44 / 360 | 202 / 198 |
| Biblioteca, prod | 43 / 357 | 202 / 198 |
| Utilizadores, staging | 45 / 360 | 204 / 200 |
| Utilizadores, prod | 44 / 358 | 204 / 199 |

Recuperação em `illu`: a mesma prova de [4.2](#42-revogação-automática).

### Continuidade em falhas e atualizações

Resposta a P4 e ao NFR 7, em staging e com a procura normal. Mediana de 3 repetições em `illu`:

| Serviço | Caso | Deteção | Reposição | Falhas durante | p95 antes e durante |
|---|---|---:|---:|---:|---:|
| Biblioteca | `crash`: uma instância termina | 0 s | 50 s (45 a 51) | 3 em 15 001 (0,02%) | 19 e 27 ms |
| Biblioteca | `hang`: uma instância deixa de responder | 42 s (37 a 44) | 134 s (129 a 136) | 102 em 40 166 (0,25%) | 22 e 23 ms |
| Biblioteca | `dependency`: utilizadores em baixo 1 minuto | | 118 s (117 a 121) | 0 em 35 400 | 157 e 61 ms |
| Biblioteca | `same`: atualização | | Falhou, 1 ensaio | 124 em 136 256 (0,09%), no ensaio todo | 1 989 ms, no ensaio todo |
| Biblioteca | `health`: versão que nunca fica saudável | 115 s (114 a 118) | 159 s (159 a 163) | 0 em 47 700 | 19 e 24 ms |
| Biblioteca | `canary`: versão que avaria com tráfego | cerca de 1 s depois da avaria | 6 s depois da avaria | 3 em 39 900 (0,01%) | 19 e 55 ms |
| Utilizadores | `crash` | 0 s | 33 s (33 a 37) | 0 em 823 | 92 e 441 ms |
| Utilizadores | `hang` | 38 s (37 a 43) | 112 s (107 a 116) | 83 em 2 765 (3,13%) | 92 e 567 ms |
| Utilizadores | `same` | | 283 s (282 a 286) | 0 em 7 075 | 93 e 94 ms |
| Utilizadores | `health` | 114 s (114 a 228) | 159 s (159 a 273) | 0 em 3 975 | 90 e 91 ms |
| Utilizadores | `canary` | 1 s depois da avaria | 6 s depois da avaria | 0 em 2 775 | 91 e 92 ms |

Medido em 2027-01-02 (`lms-load` #5 a #10, [dados](evidencias/3.x-continuidade)). A procura normal foi de 300 pedidos/s na biblioteca e 25 nos utilizadores.

**Resposta a P4, face aos [critérios](protocolo-medicao.md#2-cenários-e-pressupostos):**

- **Versões más: cumpre.** O canary e o Swarm repuseram sempre a versão anterior, com 0,01% de falhas ou menos.
- **Utilizadores em baixo: cumpre.** Quem já tinha token continuou a usar a biblioteca, sem erros. Entretanto, os registos responderam 503.
- **Instância que termina: cumpre durante a falha, não depois.** A instância nova entra ao serviço ainda lenta, e a biblioteca passa cerca de 3 minutos com p95 acima de 4 s e 0,18% de erros.
- **Instância que deixa de responder: não cumpre.** A biblioteca demora 134 s a repor, acima dos 2 minutos. Os utilizadores têm 3,13% de falhas, acima de 1%, porque metade dos pedidos fica à espera até à deteção.
- **Atualização: cumpre nos utilizadores, não na biblioteca.** Na biblioteca, com 300 pedidos/s, o canary passou, mas depois da troca as duas instâncias novas estavam lentas ao mesmo tempo. Um smoke test ficou sem resposta em 10 s e `deploy.sh` repôs a versão anterior. Os deploys reais, com poucos pedidos, passaram sempre.

**Causa comum na biblioteca:** uma instância nova, limitada a 1 CPU, demora cerca de 3 minutos a atingir o débito normal, e é considerada saudável muito antes disso.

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

**Com mais carga**, no caso `same` de [continuidade](#continuidade-em-falhas-e-atualizações): os utilizadores não perderam nenhum pedido, com 25 por segundo. A biblioteca, com 300 por segundo, passou nos dois passos do canary sem erros, mas a troca final falhou e foi revertida.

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

**Em `illu`, em staging, com 300 pedidos por segundo** (`lms-load` #5). A versão nova passa os smoke tests, recebe 10% dos pedidos e o processo termina:

| | Execução 1 | Execução 2 |
|---|---:|---:|
| Canary com 10% dos pedidos | 96 s | 93 s |
| A versão nova avaria | 128 s | 125 s |
| Detetada, e os pedidos voltam todos à versão atual | 129 s | 126 s |
| Canary retirado | 134 s | 132 s |
| Pedidos falhados, durante o deploy | 3 em 40 200 | 3 em 39 600 |
| Pedidos falhados depois | 0 em 68 277 | 0 em 68 312 |
| Saída de `deploy.sh` | 1, que falha o build | 1 |

Logs: [execução 1](evidencias/4.2-revogacao.log), [execução 2](evidencias/4.2-revogacao-2.log) e [pedidos de 10 em 10 segundos](evidencias/4.2-estado-final.csv). A terceira repetição e as três dos utilizadores tiveram o mesmo resultado.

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
- **Uma instância nova da biblioteca demora cerca de 3 minutos a aquecer**, e entra ao serviço antes disso. Com muita procura, um deploy pode falhar.

## Questões em aberto

| Questão | Com quem | Solução atual |
|---|---|---|
| O enunciado pede a notificação com aprovação no serviço A; a grelha pede-a no B | Docente | Segue a grelha |
| Grupo de um estudante, quando o enunciado prevê 2 ou 3 | Docente | Uma estratégia de rollout e uma de release |
| Valor de Y, base dos 25%, e limites de latência, erros e recuperação | Product Owner | [Pressupostos do protocolo](protocolo-medicao.md#2-cenários-e-pressupostos) |

- [ ] Registar as respostas e a data.
- [x] Não há código nem medições partilhados com ARQSOFT.
