# Projeto 2: relatório

Cada serviço da biblioteca é testado, implantado e lançado sozinho, por um pipeline Jenkins próprio. Uma versão nova passa por dev e staging, chega a prod através de um canary e é retirada automaticamente se falhar. Uma feature flag decide, em separado, quem vê uma funcionalidade nova.

**Grupo:** um estudante (1250491). **Servidor de avaliação:** `illu`. Medições de 2026-12-26 a 2027-01-02.

| Documento | Conteúdo |
|---|---|
| [evidencias.md](evidencias.md) | A prova de cada subcritério |
| [implementacao.md](implementacao.md) | Decisões, alternativas e código em detalhe |
| [protocolo-medicao.md](protocolo-medicao.md) | O que se mede, como e com que critérios |
| [README](../../project-2-source/README.md) | Comandos |

## Resumo

| # | Subcritério | Peso | Resultado em `illu` | Por provar ou por cumprir |
|---|---|---:|---|---|
| [1.1](#11-análise-estática) | Análise estática | 0,17% | O gate bloqueia um problema novo | |
| [1.2](#12-testes-unitários) | Testes unitários | 0,17% | Uma asserção falhada para o build | |
| [1.3](#13-testes-de-mutação) | Mutação | 0,17% | 85% e 60% dos mutantes do domínio mortos | |
| [1.4](#14-contratos) | Contratos | 6% | Versão incompatível bloqueada antes do deploy | |
| [1.5](#15-imagem-versionada) | Imagem versionada | 3,5% | Tag com o commit, e digest | |
| [2.1](#21-ambiente-como-código) | Ambiente como código | 14% | Três ambientes dos mesmos ficheiros; staging apagado e recriado em 11 minutos | |
| [2.2](#22-registo-de-imagens) | Registo de imagens | 6% | O digest publicado é o que corre | |
| [3.1](#31-deploy-automático-do-serviço-a) | Deploy automático de A | 3% | Chega a prod sem aprovação; uma falha é reposta | |
| [3.2](#32-deploy-do-serviço-b-com-aprovação) | Deploy de B com aprovação | 7,5% | Notificação, aprovação e rejeição | Expiração, não testada |
| [3.3](#33-servidor-docker-remoto) | Servidor remoto | 7,5% | Seis endereços acessíveis | |
| [3.4](#34-testes-de-carga) | Testes de carga | 9% | Utilizadores: mais 50% com 3 instâncias | A biblioteca não chega aos 25%: o limite é a máquina |
| [3.5](#35-escala-por-script) | Escala por script | 6% | Sobe e desce sozinho; menos 22% de instâncias nos utilizadores | Na biblioteca, escalar não ajuda nesta máquina |
| [3.6](#36-smoke-tests) | Smoke tests | 1,5% | Passam, e travam uma promoção | |
| [3.7](#37-health-checks) | Health checks | 1,5% | Substituição e rollback automático, em prod | |
| [3.8](#38-canary) | Canary | 9% | Promoção e recuperação | |
| [4.1](#41-exposição-gradual) | Exposição gradual | 9% | 0 falhas em 14 636 pedidos | |
| [4.2](#42-revogação-automática) | Revogação automática | 13,5% | 6 revogações em 6, com carga, 1 s depois da avaria | |
| [4.3](#43-dark-launch-e-kill-switch) | Dark launch e kill switch | 9% | Todos os estados, em prod | |
| [4.4](#44-release-beta) | Release beta | 13,5% | 108 usos em prod, sem erros | |

| Requisito do enunciado | Resposta |
|---|---|
| NFR 1: mais 25% de desempenho em alta procura | Utilizadores: mais 50% com 3 instâncias. Biblioteca: não cumpre com mais instâncias; as otimizações deram mais 36% ([3.4](#34-testes-de-carga)) |
| NFR 2: usar os recursos com parcimónia | `scale.sh` aumenta e reduz: menos 22% de instâncias nos utilizadores ([3.5](#35-escala-por-script)) |
| NFR 3: implantar e lançar sem interrupção | Canary e troca gradual ([4.1](#41-exposição-gradual)) |
| NFR 4: implantar cada serviço sozinho | Um pipeline por serviço, com contratos ([1.4](#14-contratos)) |
| NFR 5: dev, staging e prod | Três stacks de Swarm ([2.1](#21-ambiente-como-código)) |
| NFR 6: rollback automático se o health check falhar | Política do Swarm, provada em prod ([3.7](#37-health-checks)) |
| NFR 7: continuidade em atualizações e falhas parciais | Cumprido em parte ([Continuidade](#continuidade-em-falhas-e-atualizações)) |
| Duas instâncias em staging e outras duas em prod | 2 réplicas por serviço em cada um |
| Notificação com link para aceitar ou rejeitar, no serviço A | Está no serviço B, como pede a grelha ([Questões em aberto](#questões-em-aberto)) |

## 1. Integração contínua

### 1.1 Análise estática

PMD e SpotBugs correm em paralelo com os testes. Um problema acima da base deixa o build `UNSTABLE`, e um build `UNSTABLE` não é implantado. A base é de 58 (PMD) e 188 (SpotBugs) na biblioteca, e de 23 e 45 nos utilizadores.

O gate do PMD na biblioteca ([Jenkinsfile](../../project-2-source/psoft-project-2024-g1/Jenkinsfile)):

```groovy
recordIssues(
    tools: [pmdParser(pattern: "${DIR}/target/pmd.xml")],
    qualityGates: [[threshold: 59, type: 'TOTAL', criticality: 'UNSTABLE']])
```

- **Decisão:** limitar o total, e não só os problemas novos. O gate inicial contava os novos e, sem um build de referência, via sempre zero; uma variável por usar chegou a dev. Depois da correção, o mesmo problema é bloqueado.
- **Falso positivo:** o PMD acusa `Password passwordCheck = new Password(password)`, em `User.setPassword`, por a variável não ser lida. O construtor valida a password, por isso a linha fica.
- **Limite:** corrigir um problema e acrescentar outro passa.

### 1.2 Testes unitários

| Serviço | Unitários | Integração e sistema | Linhas | Ramos |
|---|---:|---:|---:|---:|
| Biblioteca | 315 (5 ignorados) | 124 (4 ignorados) | 77% | 23% |
| Utilizadores | 44 (1 ignorado) | 30 (1 ignorado) | 65% | 20% |

Os colaboradores são substituídos por Mockito, sem Spring nem base de dados. Os testes ignorados documentam defeitos conhecidos.

**Limite:** a cobertura de ramos é baixa. Os mínimos do gate estão logo abaixo dos valores atuais, para impedir que desçam.

### 1.3 Testes de mutação

PIT corre nos dois pipelines, só com os testes unitários.

| Serviço | Todas as classes | Mínimo do gate | Só o domínio (`*.model`) |
|---|---:|---:|---:|
| Biblioteca | 16% (451 de 2 889) | 14% | 85% (232 de 274) |
| Utilizadores | 13% (73 de 551) | 12% | 60% (39 de 65) |

O valor global inclui controladores, configuração e código gerado, que os testes unitários não exercitam. O do domínio é o que os mede. Sobreviventes analisados:

- **Relevante:** em `Lending`, nenhum teste via se o comentário da devolução ficava guardado. Um teste novo mata esse mutante (de 26 para 27 em 31).
- **Equivalentes:** em `Lending`, retirar dois cálculos do construtor não muda nada, porque os getters os repetem.
- **Não exercitados:** em `Role`, `equals` e `hashCode` são gerados pelo Lombok.

### 1.4 Contratos

A biblioteca declara com Pact o que usa dos utilizadores: 8 interações REST e o formato do token. `contracts.sh` bloqueia o deploy se a versão a implantar for incompatível com a do outro serviço **que está nesse ambiente**. Provado nos dois sentidos: versões diferentes mas compatíveis passaram, e uma biblioteca que exigia `email` no token foi bloqueada.

- **Decisão:** contratos no git, sem Pact Broker. Há menos um serviço para manter, mas só serve com os dois serviços no mesmo repositório.
- **Limite:** um contrato não garante o comportamento completo. Isso cabe aos testes e aos smoke tests.

### 1.5 Imagem versionada

A imagem leva o jar que passou nos testes, numa base só com JRE e com um utilizador sem privilégios. O commit fica na tag, numa label e em `GET /api/public/environment`. Tem 439 MB descomprimida; a base com JRE poupa 109 MB por download face à que tem JDK.

A imagem, sem os comentários ([Dockerfile](../../project-2-source/psoft-project-2024-g1/Dockerfile)):

```dockerfile
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN addgroup -S app && adduser -S app -G app && mkdir /app/uploads-psoft-g1 && chown app:app /app /app/uploads-psoft-g1
USER app
COPY target/*.jar app.jar
ARG GIT_COMMIT=local
ENV APP_COMMIT=$GIT_COMMIT
EXPOSE 8080
HEALTHCHECK --interval=10s --timeout=5s --start-period=90s --start-interval=2s --retries=3 \
    CMD wget -q -O /dev/null http://127.0.0.1:8080/actuator/health
ENTRYPOINT ["java", "-jar", "app.jar"]
```

**Limite:** a imagem base é indicada por uma tag, que pode mudar. Por isso o deploy usa o digest.

## 2. Ambiente e registo

### 2.1 Ambiente como código

Os três ambientes nascem dos mesmos ficheiros, em [stack/](../../project-2-source/stack/). Só mudam portas, nomes, réplicas e segredos.

| Ambiente | Biblioteca | Utilizadores | Instâncias por serviço |
|---|---:|---:|---:|
| dev | 8180 | 8184 | 1 |
| staging | 8280 | 8284 | 2 |
| prod | 8380 | 8384 | 2 |

**Recriação:** staging foi apagado em 12 s: serviços, rede e volumes, com os dados. Os dois pipelines voltaram a criá-lo sem passos manuais no servidor, e os smoke tests passaram. Da eliminação aos dois serviços com 2 instâncias passaram menos de 11 minutos, com a construção e todos os testes incluídos. Dev e prod continuaram a responder, e nenhum dos seus contentores foi substituído durante a eliminação. Os segredos do Swarm não foram apagados. Não estão no git: se faltarem, o deploy cria-os a partir das credenciais do Jenkins.

- **Decisão:** Docker Swarm em vez de Compose, porque atualiza sem interrupção, reverte e substitui instâncias. Os segredos são ficheiros do Swarm, e não variáveis de ambiente, que aparecem em `docker inspect`.
- **Limites:** um só nó, e uma instância de cada base de dados e do proxy. A chave da API Ninjas continua no git.

### 2.2 Registo de imagens

`publish.sh` publica no GitHub Container Registry, e o deploy usa o digest. A mesma imagem passa por dev, staging e prod, e todas as instâncias correm o digest publicado. Uma tag existente nunca é reconstruída.

Uma versão já publicada não é reconstruída ([publish.sh](../../project-2-source/publish.sh)):

```sh
if docker pull -q "$image" >&2; then
    echo "$image was already published: not built again" >&2
else
    docker build --build-arg "GIT_COMMIT=$commit" \
        -t "$image" "$dir" >&2
    docker push "$image" >&2
fi
```

- **Decisão:** registo do GitHub em vez de um próprio, porque não se perde com a máquina.
- **Limite:** sem o GitHub não há versões novas.

## 3. Deploy

### 3.1 Deploy automático do serviço A

A biblioteca segue de dev para staging e prod sem intervenção, se cada etapa passar. Uma promoção completa demorou 24 min 41 s, incluindo a espera pelos deploys dos utilizadores. `deploy.sh` confirma a imagem, o commit de cada instância e os smoke tests, e repõe a versão anterior se algo falhar, como em `lms-library/main` #11.

Cada ambiente passa por esta função, com um `lock` partilhado pelos dois serviços ([Jenkinsfile](../../project-2-source/psoft-project-2024-g1/Jenkinsfile)):

```groovy
def deploy(String target) {
    lock("lms-${target}") {
        sh "project-2-source/contracts.sh ${target} \$SERVICE"
        withCredentials([file(credentialsId: "lms-${target}-secrets", variable: 'SECRETS_FILE')]) {
            withRegistry {
                sh "project-2-source/deploy.sh ${target} \$SERVICE \$IMAGE \$GIT_COMMIT"
            }
        }
    }
}
```

**Risco:** sem aprovação, um erro que os testes não apanhem chega a prod. O canary limita a parte dos pedidos afetada.

### 3.2 Deploy do serviço B com aprovação

Os utilizadores param antes de prod. O pipeline envia um email com o link para o serviço em staging e espera um dia pela decisão.

| Resposta | Resultado |
|---|---|
| Aprovar | Implanta; o nome de quem aprovou fica no build |
| Rejeitar | Build `ABORTED`; prod ficou na versão anterior |
| Sem resposta | Igual a rejeitar, ao fim de um dia. Configurado, mas não testado |

A aprovação, sem um comentário ([Jenkinsfile](../../project-2-source/lms-authnusers/Jenkinsfile)):

```groovy
options { timeout(time: 1, unit: 'DAYS') }
input {
    message 'Deploy the users service to production?'
    ok 'Deploy'
    submitterParameter 'APPROVER'
}
```

**Limite:** o pipeline não restringe quem aprova, e ocupa um executor enquanto espera.

### 3.3 Servidor Docker remoto

O destino é `illu`: Ubuntu 24.04, 8 núcleos e 15 GB, acessível por Tailscale. Os seis endereços responderam a partir de outra máquina. O docente aceitou uma máquina em vez de uma por ambiente.

**Limites:** o tráfego não usa HTTPS, só está protegido pelo Tailscale. A máquina, que também aloja o Jenkins, é um ponto único de falha.

### 3.4 Testes de carga

O perfil, os dados, as condições e os critérios foram escritos antes, no [protocolo](protocolo-medicao.md). Um ensaio passa com p95 abaixo de 500 ms, menos de 1% de erros e menos de 1% de pedidos não enviados. O pico é 1,5 vezes o que 2 instâncias aguentam.

**Pico** (P2), mediana de 3 repetições, com mínimo e máximo. "Servidos" só conta respostas com sucesso:

| Serviço | Instâncias | Pedidos/s servidos | Face a 2 | p95 | Erros |
|---|---:|---:|---:|---:|---:|
| Utilizadores, pico de 75 | 2 | 49,9 (45,2 a 53,0) | | 3 421 ms | 0,00% |
| | 3 | 75,0 (75,0 a 75,0) | **+50%** | 102 ms | 0,00% |
| | 4 | 75,0 (75,0 a 75,0) | **+50%** | 91 ms | 0,00% |
| Biblioteca, pico de 1 200 | 2 | 692 (459 a 694) | | 2 646 ms | 0,00% |
| | 3 | 598 (520 a 674) | −14% | 5 312 ms | 0,50% |
| | 4 | 578 (493 a 660) | −16% | 5 417 ms | 0,08% |

- **Utilizadores: cumprem o NFR 1.** O limite é o CPU da instância, por causa do login; a base de dados fica em 3%. A quarta instância não acrescenta nada.
- **Biblioteca: não cumpre.** No pico, staging gasta 5,5 a 6,5 dos 8 núcleos da máquina, e 2 estão reservados para o gerador. Só a base de dados gasta 3,3. Uma instância nova disputa o mesmo processador, em vez de o acrescentar.

**Otimização da biblioteca.** As primeiras campanhas mostraram a base de dados saturada. Foram encontradas e corrigidas duas causas:

| | Antes | Só os índices | Índices e leitura em lote |
|---|---:|---:|---:|
| Capacidade de uma instância | 300/s | 300/s | 400/s |
| CPU da base de dados a 300/s | 109% | 88% | não medido |
| Servidos no pico, com 2 instâncias | 508/s | 339/s, 1 repetição | 692/s (**+36%**) |

1. `book_authors` não tinha índices, e cada leitura percorria as 5 014 linhas.
2. Uma pesquisa fazia uma consulta por cada livro encontrado, para ler os autores.

A correção, em `Book`:

```java
@ManyToMany
// Without them, reading the authors of a book or the books of an author goes through the whole table
@JoinTable(indexes = {
        @Index(name = "ix_book_authors_book", columnList = "book_pk"),
        @Index(name = "ix_book_authors_author", columnList = "authors_author_number")
})
@BatchSize(size = 50) // the authors of up to 50 books in one query, instead of one query for each book
private List<Author> authors = new ArrayList<>();
```

Os picos foram diferentes (900 antes, 1 200 depois), mas os dois ficaram acima do que o serviço aguentou. Para ganhar mais, seria preciso pôr a base de dados noutra máquina.

**Variabilidade:** a primeira repetição de cada campanha é a pior, porque as instâncias ainda estão frias. Antes das correções, uma delas teve 77,66% de erros: com a sobrecarga, os health checks falharam e o Swarm reiniciou as duas instâncias ao mesmo tempo. O health check não distingue uma instância avariada de uma sobrecarregada.

**Capacidade** (P1): 400 pedidos/s por instância na biblioteca e 25 nos utilizadores. Os dois valores são marginais: falharam no primeiro ensaio e passaram na repetição.

### 3.5 Escala por script

`scale.sh` lê os pedidos por segundo no proxy e calcula as instâncias, entre 2 e 4, a partir da capacidade medida. A margem de 30% (`TARGET=70`) cobre o arranque da instância seguinte:

```sh
wanted=$(((rate * 100 + capacity * TARGET - 1) / (capacity * TARGET))) # rounded up
```

Sobe logo, e só desce ao fim de um minuto com instâncias a mais.

**Elasticidade** (P3), com um pico de 2 minutos. Mediana de 3 repetições:

| Serviço | Configuração | Instâncias antes, no pico e depois | Em média | p95 | Erros |
|---|---|---|---:|---:|---:|
| Utilizadores | `scale.sh` | 2, 4 e 2 | 3,1 | 128 ms | 0,00% |
| | 2 fixas | 2 | 2 | 2 699 ms | 0,00% |
| | 4 fixas | 4 | 4 | 91 ms | 0,00% |
| Biblioteca | `scale.sh` | 2, 3 e 2 | 2,2 | 2 967 ms | 0,35% |
| | 2 fixas | 2 | 2 | 2 390 ms | 0,00% |
| | 4 fixas | 4 | 4 | 4 980 ms | 0,35% |

- **Utilizadores: cumprem o NFR 2.** Servem o mesmo que 4 fixas, com menos 22% de instâncias. Passaram em 2 de 3 repetições: na outra, o p95 foi de 772 ms, porque a procura subiu mais depressa do que o arranque.
- **Biblioteca: o mecanismo funciona, mas não ajuda.** Sobe em 70 s e volta a descer, mas a instância nova disputa o processador da máquina. Nesta máquina, 2 fixas é a melhor configuração.

- **Decisão:** usar os pedidos por segundo, e não o CPU, porque o Java gasta muito CPU a arrancar sem servir pedidos.
- **Limite:** o script reage, não prevê. Um pico brusco pode ser mais rápido do que o arranque das instâncias.

### 3.6 Smoke tests

Depois de cada deploy, `smoke.sh` confirma pelo proxy a saúde, a API publicada, 401 sem token, o login e 200 com token. Uma configuração errada, que passou no build, nos testes e nos health checks, foi apanhada só aqui: dev voltou à versão anterior e staging não foi tocado.

**Limite:** um erro de lógica que responda 200 passa.

### 3.7 Health checks

Cada contentor consulta o seu `/actuator/health`, que inclui a base de dados, de 10 em 10 segundos. Três falhas seguidas retiram a instância; um intervalo menor daria falsos alarmes em picos.

| Falha provocada em prod, com 5 pedidos por segundo | Deteção | Reposição | Pedidos falhados |
|---|---:|---:|---:|
| Instância da biblioteca deixa de responder | 37 s | 113 s | 16 em 731, só até à deteção |
| Versão que nunca fica saudável | 308 s | 353 s, pelo rollback do Swarm | 0 em 1 918 |

O rollback automático é a política de atualização do Swarm ([library.yml](../../project-2-source/stack/library.yml)):

```yaml
update_config: &update
  parallelism: 1
  order: start-first
  # An instance that fails or becomes unhealthy (3 checks, 10s apart) within this time brings back the previous version
  monitor: 45s
  failure_action: rollback
  max_failure_ratio: 0
rollback_config:
  <<: *update
  failure_action: pause
```

**Não deteta:** erros de lógica com resposta 200, nem lentidão abaixo dos 5 s. Se a base de dados falhar, todas as instâncias ficam não saudáveis.

### 3.8 Canary

Estratégia de rollout escolhida. Uma instância da versão nova passa os smoke tests sem tráfego, recebe 10% e depois 50% dos pedidos, e só então as atuais são trocadas, uma a uma.

A divisão dos pedidos é um ficheiro que o proxy relê logo; `$1` é a percentagem do canary ([deploy.sh](../../project-2-source/deploy.sh)):

```yaml
$service-split:
  weighted:
    services:
      - name: $service@swarm
        weight: $((100 - $1))
      - name: $service-canary@swarm
        weight: $1
```

- **Alternativas:** blue/green duplica as instâncias e um problema atinge todos os pedidos de uma vez; só o rolling update não limita a parte afetada.
- **Promoção:** sem erros em nenhum passo, nos dois serviços, em staging e prod. **Recuperação:** ver [4.2](#42-revogação-automática).
- **Risco:** duas versões usam o mesmo esquema ao mesmo tempo, por isso cada alteração tem de ser compatível com a versão anterior.

### Continuidade em falhas e atualizações

Resposta a P4 e ao NFR 7, em staging e com a procura normal. Mediana de 3 repetições, exceto na atualização da biblioteca, com uma por versão:

| Falha | Serviço | Deteção | Reposição | Pedidos falhados durante | Cumpre |
|---|---|---:|---:|---:|---|
| Uma instância termina | Biblioteca | 0 s | 50 s | 0,02% | Sim |
| | Utilizadores | 0 s | 33 s | 0,00% | Sim |
| Uma instância deixa de responder | Biblioteca | 42 s | 134 s | 0,25% | Não: mais de 2 min |
| | Utilizadores | 38 s | 112 s | 3,13% | Não: mais de 1% |
| Utilizadores em baixo 1 minuto | Biblioteca | | 118 s | 0,00% | Sim |
| Versão que nunca fica saudável | Biblioteca | 115 s | 159 s | 0,00% | Sim |
| | Utilizadores | 114 s | 159 s | 0,00% | Sim |
| Versão que avaria com tráfego | Biblioteca | 1 s | 6 s | 0,01% | Sim |
| | Utilizadores | 1 s | 6 s | 0,00% | Sim |
| Atualização | Biblioteca | | Revertida, 2 em 2 | 0,13% | Não: p95 acima de 500 ms |
| | Utilizadores | | 283 s | 0,00% | Sim |

As falhas foram medidas com a versão `1e88f94`, anterior às otimizações da biblioteca, que não mudam estes mecanismos.

- **Instância que deixa de responder:** metade dos pedidos espera até à deteção. Um intervalo menor no health check detetava mais cedo, com mais falsos alarmes.
- **Depois de uma instância terminar**, a biblioteca passa cerca de 3 minutos com p95 acima de 4 s, porque a nova é considerada saudável ainda fria.
- **Atualização da biblioteca:** foi tentada antes das otimizações, com 300 pedidos/s, e depois, com 400. Nas duas vezes o canary passou sem erros, mas depois da troca as duas instâncias estavam frias ao mesmo tempo. Um smoke test ficou sem resposta em 10 s e `deploy.sh` repôs a versão anterior. O serviço continuou a responder, com 0,13% de falhas. O deploy da mesma versão pelo pipeline, com poucos pedidos, passou em staging e em prod. A correção a experimentar é esperar entre a troca das duas instâncias (`delay` em `update_config`), à custa de deploys mais lentos.

## 4. Release

O deploy põe a versão a correr; a release decide quem a vê. Há dois controlos independentes:

| Controlo | Decide por | Serve para |
|---|---|---|
| Pesos do canary, no proxy | Pedido | Expor uma **versão** aos poucos e retirá-la |
| Feature flag, na base de dados | Utilizador | Mostrar ou esconder uma **funcionalidade**, sem deploy |

### 4.1 Exposição gradual

Cada passo exige o canary saudável, os smoke tests a passar e no máximo 1% de respostas 5xx. Lançamento de `7009932`, medido de outra máquina com cerca de 1,5 pedidos por segundo a cada porta:

| Serviço | Duas versões ao mesmo tempo | p95 antes, durante e depois | Falhas |
|---|---:|---:|---:|
| Utilizadores, staging | 2 min 57 s | 168, 131 e 175 ms | 0 em 3 658 |
| Biblioteca, staging | 2 min 58 s | 158, 193 e 172 ms | 0 em 3 660 |
| Utilizadores, prod | 2 min 55 s | 160, 176 e 174 ms | 0 em 3 660 |
| Biblioteca, prod | 2 min 59 s | 170, 195 e 164 ms | 0 em 3 658 |

- **Problema encontrado e corrigido:** um lançamento anterior perdeu 8 a 9 pedidos por porta na troca do proxy.
- **Limites:** com poucos pedidos por segundo, uma interrupção muito curta pode não ser vista. O mesmo utilizador pode alternar entre versões.

### 4.2 Revogação automática

Enquanto a versão nova recebe pedidos, `deploy.sh` vigia-a a cada segundo. Se falhar, os pedidos voltam primeiro à versão atual, e só depois o canary é retirado e o build falha.

Em staging, com 300 pedidos por segundo na biblioteca, uma versão nova passa os smoke tests, recebe 10% dos pedidos e o processo termina. A avaria foi detetada em 1 s e o canary retirado em 6 s, com 3 falhas em 40 200 pedidos. O build falha. Aconteceu o mesmo nas 6 repetições, 3 em cada serviço.

A vigilância, verificada a cada segundo ([deploy.sh](../../project-2-source/deploy.sh)):

```sh
if [ -z "$(docker ps -q --filter "label=com.docker.swarm.service.name=$canary" --filter health=healthy)" ]; then
    echo "canary: it is not healthy any more" >&2
    broken=yes
else
    # shellcheck disable=SC2046 # three numbers
    set -- "$1" $(since "$service-canary" "$1")
    # With fewer, a single error would be too many
    [ "$2" -lt 100 ] || few_errors "$2" "$3" || broken=yes
fi
if [ -n "$broken" ]; then
    in_gateway rm -f "/routes/$service.yml" || true
    echo "canary: no more requests" >&2
    stop_tests
    return 1
fi
```

- **Melhoria a partir das medições:** a saúde só era verificada no fim do passo. Num caso provocado a 50%, a vigilância contínua baixou as falhas de 7,04% para 0,08%.
- **Decisão:** revogar pelos pesos do proxy, e não por rollback, porque as instâncias atuais nunca saíram.
- **Limites:** só conta respostas 5xx e smoke tests. Depois do deploy, uma versão que comece a falhar é revertida à mão.

### 4.3 Dark launch e kill switch

A funcionalidade nova mostra livros relacionados (`GET /api/books/<isbn>/related`). Só lê dados, por isso desligá-la não deixa nada por corrigir. O estado muda no job `lms-feature`, sem deploy.

| Estado | Executa | Quem vê | Resultado em prod |
|---|---|---|---|
| `dark` | Sim, com pedidos reais | Ninguém | 108 execuções, 0 erros; 404 para os dois leitores |
| `beta` | Sim | Só a lista | 200 para o incluído, 404 para o outro |
| `on` | Sim | Todos | 200 para os dois |
| `off` (kill switch) | Não | Ninguém | 404 para os dois, 0,16 s depois da mudança e sem reiniciar instâncias |

Quem vê a funcionalidade ([FeatureFlag.java](../../project-2-source/psoft-project-2024-g1/src/main/java/pt/psoft/g1/psoftg1/featuremanagement/model/FeatureFlag.java)):

```java
public boolean isVisibleTo(final String username) {
    return state == State.ON || state == State.BETA && betaUsers.contains(username);
}
```

- **Riscos controlados:** sem estado definido, está desligada; só bibliotecários a mudam, e o log guarda as mudanças; em `dark` corre noutra thread, com fila limitada.
- **Problema encontrado e corrigido:** `feature.sh` não consultava nenhum livro, por isso o primeiro `dark` em prod não executou nada.
- **Limite:** sem base de dados ou sem utilizadores, a flag não se consegue mudar.

### 4.4 Release beta

Estratégia de release escolhida: acesso beta, com a mesma flag. Está incluído quem o operador põe na lista; todos os outros ficam de fora.

**Critério, fixado antes de medir:** passa a `on` sem erros e com p95 abaixo de 500 ms, em pelo menos 100 usos; volta a `off` caso contrário.

| Estado | Resultado | Usos | p50 | p95 |
|---|---|---:|---:|---:|
| `BETA` | `ok`, o leitor incluído | 108 | 4,0 ms | 7,2 ms |
| `BETA` | `hidden`, o excluído | 108 | | |
| `ON` | `ok`, todos | 12 | 3,7 ms | 4,8 ms |

**Decisão:** critério cumprido, passou a `on`. Ficou depois em `off`, para provar o kill switch.

- **Alternativas:** a exposição por percentagem decide por pedido, e o mesmo leitor via e deixava de ver; um teste A/B precisa de mais utilizadores.
- **Enviesamento:** as contas beta são escolhidas, e de exemplo. Os números dizem se funciona e com que rapidez, não se é útil.

## Limitações

- **Uma só máquina** aloja Jenkins, três ambientes, bases de dados e gerador de carga. As medições sofrem interferência, e não há tolerância à falha da máquina.
- **Uma só base de dados por serviço e ambiente.** Não escala com as instâncias.
- **Uma instância nova da biblioteca demora cerca de 3 minutos a aquecer**, e entra ao serviço antes disso.
- **Critérios por confirmar:** os valores de procura, latência, erros e recuperação são pressupostos nossos.

A lista completa está em [implementacao.md](implementacao.md#10-limitações) e no [protocolo](protocolo-medicao.md#7-limitações).

## Questões em aberto

| Questão | Com quem | Solução atual |
|---|---|---|
| O enunciado pede a notificação com aprovação no serviço A; a grelha pede-a no B | Docente | Segue a grelha |
| Grupo de um estudante, quando o enunciado prevê 2 ou 3 | Docente | Uma estratégia de rollout e uma de release |
| Valor de Y, base dos 25%, e limites de latência, erros e recuperação | Product Owner | [Pressupostos do protocolo](protocolo-medicao.md#2-cenários-e-pressupostos) |

Não há código nem medições partilhados com ARQSOFT.
