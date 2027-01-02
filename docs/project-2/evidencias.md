# Projeto 2: evidências

A prova de cada subcritério, num só documento. Os excertos são cópias dos logs, com cortes marcados com `[...]` e digests encurtados. Os logs completos e os dados em bruto estão na pasta [evidencias/](evidencias/), com o número do subcritério no nome. A interpretação está no [relatório](relatorio.md).

Tudo foi obtido no servidor `illu`, salvo indicação em contrário. Horas em UTC.

| # | Subcritério | O que fica provado |
|---|---|---|
| [1.1](#11-análise-estática) | Análise estática | Um problema novo impede a publicação e o deploy |
| [1.2](#12-testes-unitários) | Testes unitários | Uma asserção falhada para o build |
| [1.3](#13-testes-de-mutação) | Mutação | Valor do domínio e efeito de um teste novo |
| [1.4](#14-contratos) | Contratos | Uma versão incompatível é bloqueada antes do deploy |
| [1.5 e 2.2](#15-e-22-imagem-e-registo) | Imagem e registo | O digest publicado é o que corre |
| [2.1 e 3.3](#21-e-33-ambientes-e-servidor-remoto) | Ambientes e servidor | Três ambientes saudáveis, acessíveis de outra máquina |
| [3.1 e 3.8](#31-e-38-deploy-automático-e-canary) | Deploy automático e canary | A biblioteca chega a prod sem intervenção, com 10% e 50% |
| [3.2](#32-aprovação) | Aprovação | Espera, notificação e rejeição |
| [3.4 e 3.5](#34-e-35-carga-e-escala) | Carga e escala | Débito por número de instâncias; subida e descida |
| [3.6](#36-smoke-tests) | Smoke tests | Um erro que só eles veem repõe a versão anterior |
| [3.7](#37-health-checks) | Health checks | Substituição e rollback automático, em prod |
| [Continuidade](#continuidade) | P4 | Falhas, atualizações e rollback, com carga |
| [4.1](#41-exposição-gradual) | Exposição gradual | 0 falhas em 14 636 pedidos |
| [4.2](#42-revogação-automática) | Revogação | Retirada 1 s depois da avaria, com carga |
| [4.3 e 4.4](#43-e-44-feature-flag-em-prod) | Feature flag | Todos os estados, em prod |

## 1.1 Análise estática

`lms-library/dev` #18: uma variável por usar leva os problemas de 58 para 59 e de 188 para 189.

```text
[PMD]    - [Total (any severity)]: ≪Unstable≫ - (Actual value: 59, Quality gate: 59.00)
[SpotBugs]    - [Total (any severity)]: ≪Unstable≫ - (Actual value: 189, Quality gate: 189.00)
Stage "Deploy" skipped due to when conditional
Finished: UNSTABLE
```

Antes da correção do gate, `lms-library/dev` #17 deixou passar o mesmo problema:

```text
[PMD] No valid reference build found
[PMD]    - [New (any severity)]: ≪Success≫ - (Actual value: 0, Quality gate: 1.00)
Finished: SUCCESS
```

## 1.2 Testes unitários

`lms-users/dev` #16: as passwords de 8 caracteres passaram a ser recusadas.

```text
[ERROR]   PasswordTest.ensureEightCharactersAreAccepted:39 Unexpected exception thrown [...]
[ERROR] Tests run: 44, Failures: 3, Errors: 0, Skipped: 1
Stage "Archive" skipped due to earlier failure(s)
Stage "Deploy" skipped due to earlier failure(s)
Finished: FAILURE
```

## 1.3 Testes de mutação

Classes `*.model`, de `lms-library/main` #12 e `lms-users/main` #13. A tabela por classe está em [1.3-mutacao.txt](evidencias/1.3-mutacao.txt).

| Serviço | Mortos | Sobreviventes | Sem cobertura |
|---|---:|---:|---:|
| Biblioteca | 232 | 7 | 35 |
| Utilizadores | 39 | 5 | 21 |

`Lending`, antes e depois do teste `ensureCommentaryIsKeptWhenReturned` (medido num Mac):

```text
when,killed,survived,no_coverage,surviving lines
before,26,3,2,144 145 166
after,27,2,2,144 145
```

## 1.4 Contratos

Compatível: `lms-users/main` #11 foi comparado com a versão da biblioteca que estava em staging.

```text
+ project-2-source/contracts.sh staging users
contracts: library 1cf766f[...] with users 7009932[...], for staging
[INFO] Tests run: 9, Failures: 0, Errors: 0, Skipped: 0
contracts: compatible
```

Incompatível: em `lms-library/dev` #16, a biblioteca passou a exigir `email` no token.

```text
contracts: library 9574471[...] with users 7009932[...], for dev
    1.1) body: $ Actual map is missing the following keys: email
Finished: FAILURE
```

## 1.5 e 2.2 Imagem e registo

`lms-library/main` #10, da construção à publicação:

```text
Login Succeeded
+ project-2-source/publish.sh library
#4 [1/4] FROM docker.io/library/eclipse-temurin:21-jre-alpine@sha256:5d7689f4[...]
#8 [4/4] COPY target/*.jar app.jar
7009932a79c6: digest: sha256:1f4808a5[...] size: 856
Published ghcr.io/acacoutinho/lms-library:7009932a79c6@sha256:1f4808a5[...]
```

A imagem de cada serviço e de cada instância em execução, no fim. Os utilizadores em prod ficaram na versão anterior, porque a nova foi rejeitada:

```text
dev library ghcr.io/acacoutinho/lms-library:0522005dfb24@sha256:1045cef0[...]
instance ghcr.io/acacoutinho/lms-library:0522005dfb24@sha256:1045cef0[...] healthy
staging library ghcr.io/acacoutinho/lms-library:0522005dfb24@sha256:1045cef0[...]
instance ghcr.io/acacoutinho/lms-library:0522005dfb24@sha256:1045cef0[...] healthy
instance ghcr.io/acacoutinho/lms-library:0522005dfb24@sha256:1045cef0[...] healthy
prod library ghcr.io/acacoutinho/lms-library:0522005dfb24@sha256:1045cef0[...]
instance ghcr.io/acacoutinho/lms-library:0522005dfb24@sha256:1045cef0[...] healthy
instance ghcr.io/acacoutinho/lms-library:0522005dfb24@sha256:1045cef0[...] healthy
dev users ghcr.io/acacoutinho/lms-users:0522005dfb24@sha256:c09a498b[...]
instance ghcr.io/acacoutinho/lms-users:0522005dfb24@sha256:c09a498b[...] healthy
staging users ghcr.io/acacoutinho/lms-users:0522005dfb24@sha256:c09a498b[...]
instance ghcr.io/acacoutinho/lms-users:0522005dfb24@sha256:c09a498b[...] healthy
instance ghcr.io/acacoutinho/lms-users:0522005dfb24@sha256:c09a498b[...] healthy
prod users ghcr.io/acacoutinho/lms-users:4f5d0ad40883@sha256:aac6cf75[...]
instance ghcr.io/acacoutinho/lms-users:4f5d0ad40883@sha256:aac6cf75[...] healthy
instance ghcr.io/acacoutinho/lms-users:4f5d0ad40883@sha256:aac6cf75[...] healthy
published by lms-library/main #16: ghcr.io/acacoutinho/lms-library:0522005dfb24@sha256:1045cef0[...]
published by lms-users/main #17: ghcr.io/acacoutinho/lms-users:0522005dfb24@sha256:c09a498b[...]
published by lms-users/main #14: ghcr.io/acacoutinho/lms-users:4f5d0ad40883@sha256:aac6cf75[...]
```

## 2.1 e 3.3 Ambientes e servidor remoto

Serviços do Swarm, sem as bases de dados e as tarefas de arranque. A [lista completa](evidencias/2.1-servicos.txt) tem também redes, volumes e nomes dos segredos.

```text
lms-dev_gateway            replicated       1/1                   *:8180->8080/tcp, *:8184->8084/tcp
lms-dev_library            replicated       1/1
lms-dev_users              replicated       1/1
lms-prod_gateway           replicated       1/1                   *:8380->8080/tcp, *:8384->8084/tcp
lms-prod_library           replicated       2/2
lms-prod_users             replicated       2/2
lms-staging_gateway        replicated       1/1                   *:8280->8080/tcp, *:8284->8084/tcp
lms-staging_library        replicated       2/2
lms-staging_users          replicated       2/2
```

Respostas a partir de outra máquina:

```text
dev library http://illu:8180 {"status":"UP"} {"commit":"0522005dfb24[...]"}
dev users http://illu:8184 {"status":"UP"} {"commit":"0522005dfb24[...]"}
staging library http://illu:8280 {"status":"UP"} {"commit":"0522005dfb24[...]"}
staging users http://illu:8284 {"status":"UP"} {"commit":"0522005dfb24[...]"}
prod library http://illu:8380 {"status":"UP"} {"commit":"0522005dfb24[...]"}
prod users http://illu:8384 {"status":"UP"} {"commit":"4f5d0ad40883[...]"}
```

Staging, com os dados, apagado e recriado só pelos pipelines, `lms-users/main` #17 e `lms-library/main` #16 ([log](evidencias/2.1-recriar-staging.log)). Os segredos do Swarm não foram apagados:

```text
14:25:34 deleted in 12 s
14:25:34 left of staging: 0 containers, 0 volumes, 0 services
14:25:34 the containers of dev, prod and project 1 are the same: 14
[...]
Creating network lms-staging_default
Creating service lms-staging_users-db
Creating service lms-staging_users
users in staging now runs ghcr.io/acacoutinho/lms-users:0522005dfb24@sha256:c09a498b[...]
Creating service lms-staging_library-db
Creating service lms-staging_library
library in staging now runs ghcr.io/acacoutinho/lms-library:0522005dfb24@sha256:1045cef0[...]
[...]
14:31:57 created lms-staging_users, 2/2 running
14:35:02 created lms-staging_library, 2/2 running
```

## 3.1 e 3.8 Deploy automático e canary

`lms-library/main` #10, commit `7009932`, de dev a prod, sem intervenção:

```text
library in dev now runs ghcr.io/acacoutinho/lms-library:7009932a79c6@sha256:1f4808a5[...]
canary at 10%: 44 requests, 0 errors, 1077 ms in total; current version: 360 requests, 0 errors, 5060 ms
canary at 50%: 202 requests, 0 errors, 3028 ms in total; current version: 198 requests, 0 errors, 2454 ms
library in staging now runs ghcr.io/acacoutinho/lms-library:7009932a79c6@sha256:1f4808a5[...]
canary at 10%: 43 requests, 0 errors, 855 ms in total; current version: 357 requests, 0 errors, 4605 ms
canary at 50%: 202 requests, 0 errors, 2695 ms in total; current version: 198 requests, 0 errors, 2108 ms
library in prod now runs ghcr.io/acacoutinho/lms-library:7009932a79c6@sha256:1f4808a5[...]
```

## 3.2 Aprovação

`lms-users/main` #12 à espera, com a versão nova em staging e a anterior em prod:

```text
Deploy the users service to production?
users in staging: "commit":"c8a8009
users in prod: "commit":"7009932
```

Email recebido:

![Email com o link para aprovar ou rejeitar](evidencias/3.2-email.png)

`lms-users/main` #13, rejeitado. Prod não mudou:

```text
users in staging now runs ghcr.io/acacoutinho/lms-users:1e88f94e30ac@sha256:0b58cee0[...]
Rejected by Acácio Coutinho
Finished: ABORTED
users in prod after, at 2027-01-01T23:40:33Z: "commit":"c8a8009[...]"
```

## 3.4 e 3.5 Carga e escala

Pico com 2, 3 e 4 instâncias, 3 repetições de cada. `x2` é o número de instâncias, e `cpu` a soma das instâncias, em percentagem de um núcleo.

Utilizadores, pico de 75 pedidos por segundo (`lms-load` #12):

```text
instances  result  requests/s  errors %  p95 ms  cpu  db cpu
x2         FAIL    45.2        0.00      4071.3  167  3
x3         PASS    75.0        0.00      115.0   134  3
x4         PASS    75.0        0.00      92.2    131  3
x4         PASS    75.0        0.00      90.6    120  3
x3         PASS    75.0        0.00      95.2    116  3
x2         FAIL    49.9        0.00      3420.9  160  2
x2         FAIL    53.0        0.00      3268.5  157  2
x3         PASS    75.0        0.00      101.8   124  3
x4         PASS    75.0        0.00      91.1    120  3
```

Biblioteca com as duas correções, pico de 1 200 pedidos por segundo (`lms-load` #19):

```text
instances  result  requests/s  errors %  p95 ms  cpu  db cpu
x2         FAIL    462.6       0.76      5200.2  182  191
x3         FAIL    522.7       0.59      6683.2  268  259
x4         FAIL    493.5       0.08      5697.2  331  265
x4         FAIL    660.1       0.00      4111.5  212  324
x3         FAIL    673.6       0.00      2921.9  178  329
x2         FAIL    694.4       0.00      2569.9  164  330
x2         FAIL    691.5       0.00      2645.6  162  325
x3         FAIL    600.8       0.50      5312.0  234  290
x4         FAIL    578.7       0.11      5416.8  273  296
```

Capacidade de uma instância da biblioteca, antes, com os índices, e com as duas correções:

```text
lms-load #3   1cf766f  300 requests/s, failed at 350
lms-load #15  4f5d0ad  LIBRARY_CAPACITY=300 (failed at 350)
lms-load #17  5788796  LIBRARY_CAPACITY=400 (failed at 500)
```

Os índices em uso, em staging:

```text
 Index Scan using ix_book_authors_book on book_authors (actual time=0.048..0.049 rows=1 loops=1)
   Index Cond: (book_pk = 1005000)
```

Escala por script, com um pico de 2 minutos (`lms-load` #14 e #20, uma das repetições de cada):

```text
users     05:41:39, 69 requests/s: up to 4
          4 instances ready after 40 s
          05:44:39, 25 requests/s: down to 3
          05:45:39, 25 requests/s: down to 2
          on average 3.1 instances

library   13:22:33, 605 requests/s: up to 3
          3 instances ready after 70 s
          13:25:52, 410 requests/s: down to 2
          on average 2.2 instances
```

Dados de cada ensaio, com todos os pedidos, as condições e o CPU: [3.4-capacity](evidencias/3.4-capacity), [3.4-load](evidencias/3.4-load) e [3.5-elasticity](evidencias/3.5-elasticity).

## 3.6 Smoke tests

`lms-users/main` #12 passou em dev:

```text
ok 200 http://127.0.0.1:8184/api-docs
ok 401 http://127.0.0.1:8184/api/users/me
ok login
ok 200 http://127.0.0.1:8184/api/users/me
ok 200 http://127.0.0.1:8180/api/books?title=a
```

`lms-library/main` #11 falhou, por uma configuração errada na stack que só os smoke tests viram. Serve também de prova da reposição depois do deploy (3.1):

```text
SMOKE FAILED (dev, library): http://127.0.0.1:8180/api-docs answered 404 instead of 200
Deploy failed: library in dev is back on ghcr.io/acacoutinho/lms-library:60d35cd61622@sha256:fc1812b4[...]
Stage "STAGING" skipped due to earlier failure(s)
Stage "PROD" skipped due to earlier failure(s)
Finished: FAILURE
```

## 3.7 Health checks

Em prod, em 2027-01-02, com 5 pedidos por segundo. Uma instância da biblioteca deixa de responder:

```text
10:31:34 SIGSTOP to instance 87df07301495: it accepts connections and never answers
10:32:10 detected after 37 s: unhealthy
10:33:26 replaced after 113 s: 2 healthy
requests to prod, 5 per second: 731; by status:
     16 000
    715 200
```

Uma versão que nunca fica saudável, dada ao Swarm sem canary:

```text
10:34:33 0 s: update updating, 2 healthy, answers "commit":"1e88f94
10:39:41 308 s: update rollback_started, 2 healthy, answers "commit":"1e88f94
10:40:26 353 s: update rollback_completed, 2 healthy, answers "commit":"1e88f94
requests to prod, 5 per second: 1918; by status:
   1918 200
```

## Continuidade

Em staging, com a procura normal. Uma repetição de cada caso da biblioteca; as outras, e as dos utilizadores, estão em [3.x-continuidade](evidencias/3.x-continuidade). Em `health`, as instâncias ainda estavam frias no início.

```text
phase   seconds  requests  failed  failed %  p95 ms
crash
before  61       18001     0       0.00      14.1
during  45       13500     3       0.02      22.3
after   195      50570     90      0.18      4279.9
hang
before  60       17907     0       0.00      22.5
during  129      38664     102     0.26      22.2
after   112      25789     81      0.31      5364.3
dependency
before  60       17821     0       0.00      139.3
during  121      36300     0       0.00      69.2
after   120      35879     0       0.00      19.5
health
before  60       11713     1       0.01      3613.8
during  163      47892     0       0.00      2258.4
after   198      59192     0       0.00      25.2
canary
before  59       17524     0       0.00      19.2
during  134      40200     3       0.01      64.1
after   228      68277     0       0.00      19.3
```

A atualização da biblioteca, revertida nas duas tentativas (`lms-load` #9 e #21). A segunda, com 400 pedidos por segundo:

```text
14:18:29 canary at 10%: 2626 requests, 0 errors [...]
14:19:41 canary at 50%: 13836 requests, 0 errors [...]
14:22:19 canary: removed
14:22:32 SMOKE FAILED (staging, library): http://127.0.0.1:8280/api-docs answered 000 instead of 200
14:24:23 Deploy failed: library in staging is back on ghcr.io/acacoutinho/lms-library:5788796684f1[...]
```

## 4.1 Exposição gradual

Lançamento de `7009932`, em 2027-01-01, medido de outra máquina com cerca de 1,5 pedidos por segundo a cada porta. Todas as respostas estão em [4.1-exposicao.csv](evidencias/4.1-exposicao.csv).

| Serviço | Primeira resposta da versão nova | Última da antiga | Falhas |
|---|---|---|---:|
| Utilizadores, staging | 16:42:19 | 16:45:16 | 0 em 3 658 |
| Biblioteca, staging | 16:47:56 | 16:50:54 | 0 em 3 660 |
| Utilizadores, prod | 16:49:54 | 16:52:49 | 0 em 3 660 |
| Biblioteca, prod | 16:55:21 | 16:58:20 | 0 em 3 658 |

## 4.2 Revogação automática

`lms-load` #5, em staging, com 300 pedidos por segundo. A versão nova passa os smoke tests, recebe 10% dos pedidos e o processo termina:

```text
  96 s  canary: 10% of the requests
 128 s  the canary stopped
 128 s  canary: it is not healthy any more
 129 s  canary: no more requests
 134 s  canary: removed
Deploy failed: the canary was not accepted, library in staging stays on ghcr.io/acacoutinho/lms-library:1e88f94e30ac[...]
exit code: 1

phase,seconds,requests,failed,failed_pct,p50_ms,p95_ms,max_ms,seconds_with_failures
before,59,17524,0,0.00,7.0,19.2,70.0,0
during,134,40200,3,0.01,11.6,64.1,2566.5,1
after,228,68277,0,0.00,7.0,19.3,59.8,0
```

A [segunda execução](evidencias/4.2-revogacao-2.log) deu o mesmo resultado, com 3 falhas em 39 600 pedidos.

## 4.3 e 4.4 Feature flag em prod

O estado muda no job `lms-feature`, sem deploy:

![Execuções do job lms-feature](evidencias/4.3-job.png)

`dark`: ninguém vê, mas corre com pedidos reais. `beta`: só o leitor incluído vê. `on`: todos. `off`: ninguém.

```text
== lms-feature #37, state DARK
ok manuel@gmail.com gets 404
ok joao@gmail.com gets 404
== lms-feature #24, state BETA, betaUsers ["manuel@gmail.com"]
ok manuel@gmail.com gets 200
ok joao@gmail.com gets 404
== lms-feature #26, state ON
ok manuel@gmail.com gets 200
ok joao@gmail.com gets 200
== lms-feature #27, state OFF
ok manuel@gmail.com gets 404
ok joao@gmail.com gets 404
```

Kill switch: 0,16 s entre a mudança e a primeira resposta escondida, nas mesmas duas instâncias, sem reinícios.

```text
7723c1a471c9 10:43:16.948 related-books changed from=ON to=OFF betaUsers=1 by=9
7723c1a471c9 10:43:17.105 related-books state=OFF outcome=hidden books=0 us=0
f7e7f33892ce 10:43:17.144 related-books state=OFF outcome=hidden books=0 us=0
instance f7e7f33892ce started 2027-01-02T10:32:56Z restarts 0
instance 7723c1a471c9 started 2027-01-01T23:37:26Z restarts 0
```

Relatório de todos os usos em prod:

```text
state  outcome    uses  empty     p50 ms     p95 ms
BETA   hidden      108    108        0.0        0.0
BETA   ok          108      0        4.0        7.2
DARK   hidden      144    144        0.0        0.0
DARK   ok          108      0        3.1       37.7
OFF    hidden       36     36        0.0        0.0
ON     ok           12      0        3.7        4.8
```
