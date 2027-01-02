# Projeto 2: implementação explicada

Decisões, alternativas e código em detalhe. Os resultados finais estão no [relatório](relatorio.md), as provas em [evidencias.md](evidencias.md) e os comandos no [README](../../project-2-source/README.md).

**Âmbito:** ligação entre os dois serviços, PostgreSQL, 2 instâncias por serviço, três ambientes em Docker Swarm, canary, contratos entre os serviços e um pipeline por serviço até prod. Os três ambientes correm em Swarm em `illu`, implantados pelos pipelines. O canary promoveu a primeira versão em `illu` em 2026-12-26; a revogação só foi provocada num Mac. A release de uma funcionalidade nova é controlada por uma feature flag, testada num Mac e ainda não em `illu`. Os testes de carga, o ajuste do número de instâncias e as campanhas de falha, atualização e rollback também só foram testados num Mac.

Os excertos vêm do código atual. `...` marca linhas omitidas.

## Índice

1. [Visão geral](#1-visão-geral)
2. [Ligação entre os serviços](#2-ligação-entre-os-serviços)
3. [Biblioteca em PostgreSQL](#3-biblioteca-em-postgresql)
4. [Duas instâncias por serviço](#4-duas-instâncias-por-serviço)
5. [Imagens, saúde e versão](#5-imagens-saúde-e-versão)
6. [Três ambientes](#6-três-ambientes)
7. [Segredos](#7-segredos)
8. [Pipelines](#8-pipelines)
9. [Testes e resultados](#9-testes-e-resultados)
10. [Limitações](#10-limitações)
11. [Release por feature flag](#11-release-por-feature-flag)
12. [Carga e escala](#12-carga-e-escala)

## 1. Visão geral

Cada ambiente tem esta estrutura completa e separada:

```mermaid
flowchart LR
    C[Cliente] --> G[gateway<br/>Traefik]
    G --> L1[library 1]
    G --> L2[library 2]
    G --> U1[users 1]
    G --> U2[users 2]
    L1 -. registo e contas .-> G
    L2 -. registo e contas .-> G
    L1 & L2 --> LD[(library-db)]
    L1 & L2 --> F[(fotografias)]
    U1 & U2 --> UD[(users-db)]
```

| Peça | Responsabilidade |
|---|---|
| `psoft-project-2024-g1` (biblioteca, serviço A) | Livros, autores, géneros, leitores e empréstimos |
| `lms-authnusers` (utilizadores, serviço B) | Contas, passwords, papéis, login e emissão dos JWT |
| `gateway` | Único ponto de entrada; distribui os pedidos pelas instâncias saudáveis |
| `library-db`, `users-db` | Uma base de dados PostgreSQL por serviço |

Cada serviço tem a sua base de dados para poder ser alterado e implantado sozinho. A biblioteca nunca lê as tabelas dos utilizadores: pede os dados por REST.

## 2. Ligação entre os serviços

### Decisões

| Decisão | Porquê | Custo |
|---|---|---|
| Só os utilizadores guardam passwords e emitem tokens | Uma única fonte de verdade | A biblioteca depende deles nos registos e alterações de conta |
| A biblioteca valida o token sozinha, com a chave pública | Não precisa de uma chamada remota por pedido | Um token já emitido continua válido até expirar, mesmo que a conta seja desativada |
| A biblioteca guarda uma cópia do id, username e nome | Continua a servir os utilizadores conhecidos com o outro serviço em baixo | A cópia pode ficar desatualizada |
| REST síncrono, sem mensagens | O cliente precisa de saber logo se o registo foi aceite | O registo falha se os utilizadores estiverem em baixo |

### Emitir o token

`AuthApi.login`, nos utilizadores, assina com a chave privada:

```java
final JwtClaimsSet claims = JwtClaimsSet.builder().issuer("example.io").issuedAt(now)
        .expiresAt(now.plusSeconds(expiry)).subject(format("%s,%s", user.getId(), user.getUsername()))
        .claim("roles", scope).build();
```

- `subject` é `id,username`. A biblioteca usa o id, porque o username pode mudar depois do login.
- `roles` leva os papéis (`READER`, `LIBRARIAN`). A biblioteca usa-os para autorizar cada endpoint.
- `expiry` é 36000 segundos, ou seja, 10 horas. É longo para produção.

Este formato é um contrato entre os serviços: mudá-lo num lado parte o outro.

### Validar o token

`SecurityConfig`, na biblioteca:

```java
@Bean
public JwtDecoder jwtDecoder() {
    return NimbusJwtDecoder.withPublicKey(this.rsaPublicKey).build();
}
```

A chave pública só verifica assinaturas. Quem tiver acesso à biblioteca não consegue fabricar tokens.

### Chamar o outro serviço

`AuthServiceClient` concentra as três chamadas remotas:

| Método | Pedido | Quando |
|---|---|---|
| `registerReader` | `POST /api/public/register` | Registo de um leitor |
| `getOwnAccount` | `GET /api/users/me` | Primeiro pedido de um utilizador desconhecido |
| `updateOwnAccount` | `PATCH /api/users/me` | O leitor muda username, password ou nome |

O construtor limita o tempo de espera:

```java
        .connectTimeout(Duration.ofSeconds(2))
        .build());
requestFactory.setReadTimeout(Duration.ofSeconds(5));
```

Sem limites, um serviço de utilizadores bloqueado prenderia também as threads da biblioteca, e a falha de um passava para o outro.

Todas as chamadas passam por `call`, que traduz os erros remotos:

```java
} catch (final HttpClientErrorException.Conflict e) {
    throw new ConflictException("Username already exists!");
} catch (final HttpClientErrorException.BadRequest e) {
    throw new IllegalArgumentException(details(e));
...
} catch (final RestClientException e) {
    throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
            "The authentication service is unavailable, try again later", e);
}
```

| Resposta dos utilizadores | O cliente da biblioteca recebe |
|---|---|
| 409 | 409, username repetido |
| 400 | 400, com os detalhes da validação |
| 401, 403, 404 | 403 |
| Sem resposta, 5xx ou outro erro | 503, tentar mais tarde |

A ordem dos `catch` importa: `RestClientException` é a classe mais geral, por isso vem no fim.

### Reconhecer o utilizador

`UserService`, na biblioteca:

```java
final Long authId = Long.valueOf(jwt.getSubject().split(",")[0]);
return userRepo.findByAuthId(authId).orElseGet(() -> linkAccount(jwt));
```

Se a conta já for conhecida, não há chamada remota. Só o primeiro pedido chama `linkAccount`, que obtém a conta e cria a cópia local. É isto que mantém a biblioteca a funcionar com os utilizadores em baixo.

`linkAccount` tem uma proteção:

```java
if (user.getAuthId() != null) {
    // never hand an existing user over to a different account
    throw new AccessDeniedException("Username is linked to another account");
}
```

Sem ela, uma conta nova com um username antigo ficaria com o histórico de empréstimos de outra pessoa.

### Registar um leitor

Em `ReaderServiceImpl.create`, a chamada remota é o último passo antes de gravar:

```java
reader.setAuthId(authService.registerReader(request.getUsername(), request.getPassword(), request.getFullName()).id());

userRepo.save(reader);
return readerRepo.save(rd);
```

As validações locais (username, palavras proibidas, géneros) correm antes. Assim, um pedido inválido não deixa uma conta órfã no outro serviço. Se a gravação local falhar depois da chamada, a conta fica criada sem perfil de leitor; está anotado no código e exigiria uma compensação.

### Impedir a criação de bibliotecários

O registo é público, por isso `AuthApi.register` só aceita leitores:

```java
if (request.getRole() != null && !Role.READER.equals(request.getRole())) {
    throw new IllegalArgumentException("Only readers can sign up");
}
request.setRole(Role.READER);
```

## 3. Biblioteca em PostgreSQL

### O problema

A biblioteca usava H2 em memória, que vive dentro do processo Java. Com 2 instâncias havia 2 bases de dados: um livro criado numa não existia na outra, e reiniciar apagava tudo.

### Decisões

| Decisão | Porquê | Alternativa rejeitada |
|---|---|---|
| PostgreSQL partilhado pelas instâncias | Os utilizadores já o usavam | H2 em modo servidor: não é pensado para produção |
| Testes automáticos continuam em H2 | São rápidos e não precisam de Docker | Só PostgreSQL: mais fiel, mais lento |
| Queries que funcionam nas duas bases | Consequência da anterior | Uma versão das queries por base: código duplicado |

Para cobrir a diferença, os testes de integração também podem correr em PostgreSQL. O comando está no README.

### Driver

O `pom.xml` ganhou o driver do PostgreSQL. Em `application.properties` saiu a linha que fixava o do H2, e o Spring escolhe-o pelo URL. Sem variáveis de ambiente usa H2; com `SPRING_DATASOURCE_URL` usa PostgreSQL.

### Durações

`DATEDIFF(day, ...)` não existe em PostgreSQL. As duas médias de `SpringDataLendingRepository` passaram de SQL nativo para JPQL:

```java
@Query("SELECT AVG(CAST((l.returnedDate - l.startDate) BY DAY AS Double)) " +
        "FROM Lending l " +
        "WHERE l.book.isbn.isbn = :isbn")
Double getAvgLendingDurationByIsbn(@Param("isbn") String isbn);
```

- `(a - b) BY DAY` é sintaxe do Hibernate para a diferença em dias. O Hibernate gera o SQL próprio de cada base de dados.
- `CAST(... AS Double)` garante uma média com casas decimais.
- `l.book.isbn.isbn` percorre as entidades, e o `JOIN` manual deixou de ser preciso.
- Um empréstimo ainda não devolvido tem `returnedDate` nulo, e `AVG` ignora-o.

### Ano e mês

Em `SpringDataGenreRepository`, as funções `YEAR` e `MONTH` eram chamadas pelo nome e não existem em PostgreSQL:

```java
HibernateCriteriaBuilder cb = (HibernateCriteriaBuilder) entityManager.getCriteriaBuilder();
...
Expression<Integer> yearExpr = cb.year(lendingRoot.<LocalDate>get("startDate"));
Expression<Integer> monthExpr = cb.month(lendingRoot.<LocalDate>get("startDate"));
Expression<Long> durationInDays = cb.durationByUnit(TemporalUnit.DAY,
        cb.durationBetween(lendingRoot.<LocalDate>get("returnedDate"), lendingRoot.<LocalDate>get("startDate")));
```

O `cast` dá acesso às funções de data do Hibernate, que o JPA normal não tem. O custo é ficar dependente do Hibernate, que o projeto já usava. A versão anterior dividia nanossegundos por dia à mão; agora é o Hibernate a converter.

### Maiúsculas e minúsculas

O URL do H2 tem `IGNORECASE=TRUE`, mas o PostgreSQL distingue maiúsculas. Sem alterações, pesquisar "casa" deixava de encontrar "Casa", sem qualquer erro. As pesquisas passaram a comparar tudo em minúsculas:

```java
@Query("SELECT b FROM Book b WHERE LOWER(b.title.title) LIKE LOWER(CONCAT('%', :title, '%'))")
List<Book> findByTitle(@Param("title") String title);
```

Nos métodos cujo SQL o Spring gera a partir do nome, bastou acrescentar o sufixo, por exemplo `searchByNameNameStartsWithIgnoreCase`.

A alteração abrange livros, autores, géneros, leitores, utilizadores e palavras proibidas. Um índice normal não acelera `LOWER(coluna)`; se as medições mostrarem lentidão, cria-se um índice sobre `LOWER(...)`. As pesquisas que começam por `%` precisariam de um índice de outro tipo.

## 4. Duas instâncias por serviço

Duas instâncias são duas cópias do mesmo processo no mesmo ambiente. Servem para continuar a responder se uma falhar e para trocar de versão sem parar. Não são o mesmo que dev e prod.

### Decisões

| Problema | Decisão |
|---|---|
| Duas instâncias a criar tabelas ao mesmo tempo entram em conflito | Um job cria o esquema uma vez e termina |
| Não podem usar a mesma porta da máquina | Só o proxy publica portas |
| As fotografias são ficheiros em disco | Volume partilhado pelas instâncias da biblioteca |
| Uma instância pode falhar a qualquer momento | O Swarm só lhe envia pedidos se estiver saudável, e substitui-a |

### Inicialização única

Em [library-init.yml](../../project-2-source/stack/library-init.yml):

```yaml
  library-init:
    image: ${LIBRARY_IMAGE:?}
    command: ["--spring.main.web-application-type=none"]
    environment:
      ...
      SPRING_PROFILES_ACTIVE: bootstrap
      SPRING_JPA_HIBERNATE_DDL_AUTO: update
    ...
    deploy:
      mode: replicated-job
      ...
      restart_policy:
        condition: on-failure # the database may still be starting
```

- É a mesma imagem da biblioteca. `web-application-type=none` arranca-a sem servidor web: cria as tabelas, carrega os dados e termina.
- `replicated-job` diz ao Swarm que é uma tarefa que acaba, e não um serviço a manter de pé.
- `bootstrap` ativa as classes que inserem os dados de exemplo. Só inserem o que falta, por isso correr de novo não duplica nada.
- `update` cria ou acrescenta tabelas e colunas, sem apagar dados.

O Swarm não sabe esperar por outro serviço: ignora a ordem de arranque. Por isso o job e as instâncias estão em ficheiros separados, e é `deploy.sh` que espera pelo fim do job antes de atualizar as instâncias. Estas usam `validate`, que só confirma o esquema; um erro aparece no arranque e não a meio de um pedido.

`users-init` faz o mesmo, com uma diferença importante. O perfil `bootstrap` dos utilizadores tem `ddl-auto=create`, que apaga as tabelas. A stack impõe `update`, porque a biblioteca guarda os ids destas contas e recriá-las quebrava a ligação.

O `ddl-auto=update` não regista versões do esquema nem o reverte. Ferramentas como o Flyway fazem-no e podem justificar-se quando houver alterações entre versões.

### Proxy

Escolhi o Traefik porque descobre os serviços pelas labels do Swarm e porque suporta pesos por versão, úteis para o canary (definidos num ficheiro de configuração). O nginx também serviria, mas exigiria mais configuração à mão.

As labels de cada serviço definem o encaminhamento, em `deploy.labels`:

```yaml
        # The Swarm load balancer picks the instance: it only knows the healthy ones and drops one before stopping it
        traefik.swarm.lbswarm: "true"
        traefik.http.routers.library.rule: PathPrefix(`/`)
        traefik.http.routers.library.entrypoints: library
        traefik.http.routers.library.middlewares: library-retry
        # Only retries requests that never reached an instance
        traefik.http.middlewares.library-retry.retry.attempts: "3"
```

A distribuição faz-se em dois níveis: o Traefik escolhe o serviço e o Swarm escolhe a instância.

| Alternativa | Avaliação |
|---|---|
| `lbswarm` (escolhida) | O Swarm conhece a saúde de cada instância e retira-a antes de a parar. Sem consultas periódicas |
| Traefik a escolher a instância | O log mostra qual respondeu, mas a lista só é atualizada de tempos a tempos |

O custo é o log de acesso não indicar a instância. O retry só repete pedidos que não chegaram a nenhuma: repetir um já recebido podia, por exemplo, criar dois empréstimos.

Quando a configuração do proxy muda, o Swarm arranca o novo e só para o antigo quando o novo está saudável:

| Opção em `gateway.yml` | Efeito |
|---|---|
| `order: start-first`, com health check em `/ping` | O antigo responde enquanto o novo arranca |
| `interval: 5s` | A primeira verificação só acontece ao fim de 5 s, o que dá tempo ao novo para descobrir os serviços |
| `requestacceptgracetimeout=5s` | O antigo continua a aceitar pedidos enquanto o Swarm desvia o tráfego |
| `failure_action: rollback` | Se o novo não ficar saudável, o antigo fica, e `deploy.sh` falha antes de alterar o serviço |

Com `failure_action: pause` o antigo também ficava, mas o deploy seguinte parava-o e o ambiente deixava de responder. Foi testado e rejeitado.

### Chamadas entre serviços

```yaml
      AUTH_SERVICE_URL: http://gateway:8084 # through the gateway, so a stopped users instance is skipped
```

A biblioteca fala com o proxy e não com uma instância concreta. `gateway` é o nome do serviço na rede interna do Docker.

### Paragem ordenada

Nos dois serviços, `server.shutdown=graceful` faz a instância terminar os pedidos em curso antes de sair. O Swarm retira-a primeiro da distribuição e dá-lhe até 40 segundos (`stop_grace_period`), mais do que os 30 do Spring. Na atualização medida não se perdeu nenhum pedido.

### Estado partilhado

Os serviços não guardam sessão: cada pedido leva o seu token (`SessionCreationPolicy.STATELESS`). Por isso qualquer instância pode responder a qualquer pedido.

## 5. Imagens, saúde e versão

### Dockerfile

O dos utilizadores; o da biblioteca segue o mesmo modelo:

```dockerfile
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN addgroup -S app && adduser -S app -G app
USER app
COPY target/LMSUsers-0.0.1-SNAPSHOT.jar app.jar
...
ARG GIT_COMMIT=local
ENV APP_COMMIT=$GIT_COMMIT
EXPOSE 8080
HEALTHCHECK --interval=10s --timeout=5s --start-period=90s --start-interval=2s --retries=3 \
    CMD wget -q -O /dev/null http://127.0.0.1:8080/actuator/health
ENTRYPOINT ["java", "-jar", "app.jar"]
```

| Linha | Decisão |
|---|---|
| `21-jre-alpine` | Só o necessário para correr Java, sem compilador nem Maven |
| `USER app` | A aplicação não corre como root, o que limita os danos de uma falha |
| `COPY target/...jar` | O jar é o mesmo que passou nos testes; não é recompilado na imagem |
| `ARG` depois do `COPY` | Mudar só o commit não invalida as camadas anteriores |
| `start-period=90s` | Falhas durante o arranque não contam |
| `start-interval=2s` | No arranque verifica mais vezes, para ficar pronto mais cedo |
| `retries=3` | Só fica não saudável após 3 falhas seguidas |

O da biblioteca cria também `uploads-psoft-g1` com dono `app`. Sem isso, o volume montado nessa pasta pertenceria a root e a aplicação não podia gravar fotografias.

### Duas verificações de saúde

| Quem verifica | Para quê |
|---|---|
| Swarm (`HEALTHCHECK` da imagem) | Decidir a que instâncias envia pedidos, substituir as que falham e reverter uma atualização |
| `smoke.sh` | Confirmar que o serviço responde através do proxy |

Com os valores da imagem, uma instância que deixa de responder é detetada em cerca de 30 segundos (3 falhas seguidas, de 10 em 10 segundos) e substituída. O Docker Compose só a mostrava como não saudável. Um intervalo menor detetava mais cedo, mas aumentava os falsos alarmes em picos de carga.

`/actuator/health` inclui a ligação à base de dados. Se esta falhar, todas as instâncias ficam não saudáveis, porque nenhuma consegue responder corretamente.

O endpoint tem de ser público, porque quem verifica não tem token. Só esse caminho foi aberto:

```java
.requestMatchers(HttpMethod.GET, "/actuator/health").permitAll() // deploy health check
```

### Versão em execução

`EnvironmentApi` responde em `GET /api/public/environment`:

```java
return Map.of("activeProfiles", List.of(environment.getActiveProfiles()),
        "commit", environment.getProperty("APP_COMMIT", "local"));
```

O commit entra no build da imagem, passa para `APP_COMMIT` e é lido aqui. Assim, após um deploy, confirma-se que a versão em execução é a pretendida.

## 6. Três ambientes

### Decisões

| Decisão | Porquê |
|---|---|
| Os mesmos ficheiros em `stack/` para os três | Três cópias divergiam, e staging deixava de representar prod |
| Docker Swarm em vez de Compose | Atualiza sem interrupção, reverte versões não saudáveis e substitui instâncias que falham |
| Um ficheiro por parte (proxy, dados, instâncias) | Implantar um serviço não toca no outro |
| Só portas, nomes e réplicas mudam | O que passa em staging é o que corre em prod |
| 1 instância em dev, 2 em staging e prod | O enunciado pede 2 nesses dois; em dev poupa memória |
| Todos na mesma máquina | Aceite pelo docente; é uma limitação a assumir |

| Ambiente | Biblioteca | Utilizadores | Instâncias por serviço |
|---|---|---|---|
| dev | 8180 | 8184 | 1 |
| staging | 8280 | 8284 | 2 |
| prod | 8380 | 8384 | 2 |

Em `illu`, a 8080 é do Jenkins e as 8081 e 8082 são da aplicação do Projeto 1.

### Ficheiro de cada ambiente

`environments/staging.env`:

```bash
STACK=lms-staging
LIBRARY_PORT=8280
USERS_PORT=8284
LIBRARY_REPLICAS=2
USERS_REPLICAS=2
CANARY_STEPS="10 50"
```

`STACK` é o que separa os ambientes: o Swarm usa-o como prefixo dos serviços, da rede e dos volumes. `library-db` existe nos três, mas cada um só vê o seu.

Nos ficheiros da stack, `${LIBRARY_REPLICAS:?}` dá erro se o valor faltar. É melhor falhar do que arrancar mal configurado. `LIBRARY_IMAGE` e `USERS_IMAGE` são separadas, para implantar uma versão de um serviço sem tocar no outro.

### Isolar o proxy

O Traefik lê a API do Swarm, que mostra os serviços de toda a máquina. Sem filtro, o proxy de staging descobria também os de prod:

```yaml
      # Traefik sees every service of the machine: only use those of this environment
      - --providers.swarm.constraints=Label(`com.docker.stack.namespace`,`${STACK:?}`)
```

O Swarm põe esta label em todos os serviços da stack, por isso não foi preciso acrescentar nenhuma.

### Limitar a memória e o processador

```yaml
      JAVA_TOOL_OPTIONS: -XX:MaxRAMPercentage=60 # of the memory limit below
...
    deploy:
      resources:
        limits:
          cpus: "1"
          memory: 768M
```

Por defeito, a JVM pode usar para o heap 25% da memória que vê. Em `illu` seriam cerca de 4 GB por instância, e há 10 nos três ambientes. O limite impede que uma instância prejudique as outras.

Os 60% dão cerca de 460 MB de heap; o resto fica para threads, classes e memória nativa. São valores iniciais, a rever com os testes de carga. Em repouso, cada instância usou cerca de 300 MB.

O limite de 1 CPU veio com os testes de carga. Sem ele, uma carga em staging podia tirar o processador a prod, e uma só instância usava todos os núcleos: acrescentar outra não dava mais capacidade. O custo é um arranque mais lento e um máximo mais baixo por instância.

### Atualizar e reverter

```yaml
      update_config: &update
        parallelism: 1
        order: start-first
        monitor: 45s
        failure_action: rollback
        max_failure_ratio: 0
```

| Opção | Efeito |
|---|---|
| `parallelism: 1` | Troca uma instância de cada vez |
| `order: start-first` | Arranca a nova e só para a antiga quando a nova está saudável. Custa a memória de uma instância extra durante a troca |
| `monitor: 45s` | Continua a vigiar cada instância nova. Cobre as 3 verificações de saúde falhadas, que demoram cerca de 30 segundos |
| `failure_action: rollback` | Repõe a versão anterior sem intervenção |
| `max_failure_ratio: 0` | Basta uma falha |

É esta a política que responde ao requisito de rollback automático em produção. Tem um limite: só atua durante a atualização. Uma versão que comece a falhar mais tarde vê as suas instâncias substituídas, mas pela mesma versão.

Esta troca é um rolling update, que a grelha só aceita como estratégia de rollout em grupos de três. Por isso, em staging e prod só acontece depois de a versão nova passar no canary.

### Canary

`deploy.sh` expõe a versão nova a uma parte dos pedidos antes de alterar as instâncias atuais:

```mermaid
flowchart LR
    A[Arranca 1 instância<br/>da versão nova] --> B[Smoke tests<br/>sem tráfego] --> C[10% dos pedidos] --> D[50% dos pedidos] --> E[Rolling update<br/>das instâncias atuais] --> F[Retira o canary]
    B & C & D -->|falha| R[100% na versão atual<br/>e deploy falhado]
```

| Decisão | Porquê |
|---|---|
| Canary em vez de blue/green | Um problema atinge só uma parte dos pedidos, e basta uma instância extra em vez de duplicar o serviço |
| Também em staging | O mecanismo é ensaiado antes de chegar a prod |
| 10% e depois 50% | O primeiro passo limita os danos; o segundo mostra a versão com carga comparável à da atual |
| Limite de 1% de respostas 5xx | Valor inicial, a rever com o Product Owner |
| A duração é mostrada, mas não decide | Uma JVM acabada de arrancar é mais lenta e daria falsos alarmes |
| Canary vigiado a cada segundo durante o passo | Se avariar, os pedidos voltam logo à versão atual, sem esperar pelo fim do passo |
| Erros só contam a meio do passo a partir de 100 pedidos | Com menos, um único erro passava o limite de 1% |
| 300 pedidos gerados em cada passo | Sem tráfego real não haveria nada para medir. Os pedidos reais também contam |

**Pesos.** As labels do Swarm não permitem dividir um pedido entre dois serviços; só um ficheiro de configuração do Traefik o permite. `deploy.sh` escreve-o dentro do proxy, que o aplica sem reiniciar:

```yaml
      weighted:
        services:
          - name: library@swarm
            weight: 90
          - name: library-canary@swarm
            weight: 10
```

Sem o ficheiro, todos os pedidos vão para a versão atual: revogar é apagá-lo. Fica em memória (`tmpfs`), por isso um proxy reiniciado volta sempre ao estado seguro.

**Mesma configuração.** O serviço do canary é gerado a partir de `library.yml` ou `users.yml` por `env.sh`. Uma cópia à mão acabaria por divergir, e o canary deixava de representar a versão que se vai lançar. Só mudam o nome, uma instância, não ser substituída se falhar e a regra do header.

**Header `X-Canary: true`.** Leva o pedido ao canary seja qual for o peso. É assim que os smoke tests sabem que versão estão a testar. Qualquer cliente o pode usar.

**Medição.** O Traefik conta pedidos, erros e duração por serviço (`--metrics.prometheus`). O script lê os contadores no início e no fim de cada passo e compara. A porta das métricas não é publicada.

**Vigilância.** Enquanto os pedidos de cada passo são enviados, o script confirma a cada segundo que o contentor está saudável e que os erros não passam do limite. Se falhar, apaga primeiro o ficheiro dos pesos e só depois termina os testes, mostra os logs e retira o canary. Antes de sair, espera que o contentor desapareça, para o deploy seguinte não o confundir com o seu.

**Interrupções.** O canary é retirado mesmo que o script falhe ou o build seja cancelado (`trap`). Se for morto com SIGKILL, o canary fica com a sua parte dos pedidos até ao deploy seguinte, que começa por o retirar.

### O script `env.sh`

[env.sh](../../project-2-source/env.sh) gere um ambiente:

| Comando | Função |
|---|---|
| `./env.sh dev secrets` | Gera as passwords e chaves |
| `./env.sh dev up gateway users` | Cria os segredos no Swarm e aplica `gateway.yml` e `users.yml` |
| `./env.sh dev down` | Para o ambiente, mantém os dados e espera que a rede desapareça |

- Recusa um ambiente que não existe e para no primeiro erro (`set -eu`).
- `SECRETS_FILE` permite ao Jenkins indicar o ficheiro de uma credencial.
- `docker stack deploy` não lê ficheiros `.env`, ao contrário do Compose: o script exporta as variáveis antes.
- Um script em vez de comandos longos evita, por exemplo, juntar as portas de staging aos segredos de prod.

### Implantar

```bash
./deploy.sh staging library ghcr.io/acacoutinho/lms-library:<commit>@sha256:<digest> <commit>
```

Staging e prod usam uma imagem já construída e testada. Os ficheiros da stack não têm `build`, por isso não há forma de a reconstruir por engano.

## 7. Segredos

### Decisões

| Decisão | Porquê |
|---|---|
| Valores diferentes por ambiente | Uma fuga em dev não dá acesso a prod |
| Gerados por script, fora do git | O histórico do git guarda para sempre o que lá entra |
| Entregues em ficheiros, não em variáveis de ambiente | As variáveis aparecem no `docker inspect` |
| Cada serviço recebe só os que usa | A biblioteca não tem a chave privada dos JWT |

### Gerar

```sh
umask 077
key=$(openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 2>/dev/null)
cat > "$secrets" <<EOF
USERS_DB_PASSWORD=$(openssl rand -hex 24)
LIBRARY_DB_PASSWORD=$(openssl rand -hex 24)
BOOTSTRAP_PASSWORD=Aa1!$(openssl rand -hex 12)
JWT_PRIVATE_KEY="$key"
JWT_PUBLIC_KEY="$(echo "$key" | openssl pkey -pubout)"
EOF
```

- `umask 077` cria o ficheiro legível só pelo dono.
- `Aa1!` garante as regras de password da aplicação: maiúscula, minúscula, e número ou símbolo.
- A chave pública é calculada a partir da privada, por isso formam sempre um par.
- O script recusa substituir um ficheiro existente. O PostgreSQL guarda a password com que foi criado; com outra, a aplicação deixava de entrar.

### Entregar

```yaml
    secrets:
      - source: library_db_password
        target: spring.datasource.password
...
secrets:
  library_db_password:
    external: true
    name: ${STACK:?}_library_db_password_${SECRETS_VERSION:?}
```

O caminho de um segredo:

1. `env.sh` lê `environments/<ambiente>.secrets` e cria cada valor como segredo do Swarm, que o guarda cifrado.
2. O Swarm entrega-o ao contentor em `/run/secrets/spring.datasource.password`, em memória.
3. `SPRING_CONFIG_IMPORT: configtree:/run/secrets/` diz ao Spring para ler cada ficheiro como uma propriedade com o mesmo nome.

O código Java não mudou: continua a pedir `spring.datasource.password` e `jwt.public.key`. No PostgreSQL usa-se `POSTGRES_PASSWORD_FILE`, que a imagem oficial suporta.

Um segredo do Swarm não se altera. Por isso o nome inclui `SECRETS_VERSION`, um resumo (SHA-256) dos valores: valores novos dão nomes novos, e o deploy seguinte passa a usá-los.

### Contas de exemplo

As passwords das contas de exemplo estão no código, logo são públicas. Em `UserBootstrapper`, nos utilizadores:

```java
@Value("${bootstrap.password:}")
private String bootstrapPassword = "";
...
private String passwordOr(final String publicPassword) {
    return bootstrapPassword.isEmpty() ? publicPassword : bootstrapPassword;
}
```

Nos ambientes Docker, todas as contas usam `BOOTSTRAP_PASSWORD`. Sem essa propriedade, como nos testes, mantêm as antigas. O valor só atua quando a conta é criada: mudá-lo depois não altera contas existentes.

### Ainda no repositório

- **Chave da API Ninjas:** está no git e em uso nos três ambientes. É preciso pedir uma nova e entregá-la como segredo.
- **Chave privada JWT:** a versão do git só é usada ao correr fora do Docker.

## 8. Pipelines

### Decisões

| Decisão | Porquê | Custo |
|---|---|---|
| Um Jenkinsfile e um job por serviço | Cada serviço é testado e implantado sozinho | Os dois ficheiros são quase iguais; divergem na aprovação, só no serviço B |
| Partir do pipeline do Projeto 1 | Já funcionava neste Jenkins | |
| Deploy e smoke tests em scripts, fora do Jenkinsfile | Podem ser testados sem Jenkins e servem os dois serviços | |
| Tag da imagem igual ao commit | Liga a imagem ao código | |
| Imagens no GitHub Container Registry | Ficam fora de `illu`, com controlo de acesso, sem mais um serviço para manter | Depende do GitHub e de um token |
| Deploy por digest | Uma tag pode mudar de conteúdo; um digest não | Referências longas |
| Staging e prod só a partir da `main` | O merge é a decisão de lançar; `dev` serve para integrar | |
| Uma imagem por build, igual nos três ambientes | O que chega a prod é o que foi testado em staging | |
| Gate falhado deixa o build UNSTABLE | O relatório completo fica disponível, mas nada é implantado | |

### Etapas

```mermaid
flowchart LR
    W{Serviço<br/>alterado?} -->|não| N[Termina]
    W -->|sim| A[Build]
    A --> B[Análise estática]
    A --> C[Unitários] --> D[Integração e cobertura]
    B & D --> E[Mutação] --> F[Arquivo] --> G[Imagem]
    G --> H[Dev e<br/>smoke tests] -->|main| I[Staging e<br/>smoke tests] --> J{Serviço}
    J -->|Biblioteca| L[Prod e<br/>smoke tests]
    J -->|Utilizadores| K[Email e<br/>aprovação] --> L
```

A análise estática corre em paralelo com os testes, porque só lê o código compilado. A imagem e o deploy em dev só existem em `dev` e `main`; staging e prod, só na `main`.

### Correr só quando é preciso

Os dois serviços estão no mesmo repositório, por isso um push aciona os dois jobs. Cada um verifica se a alteração lhe diz respeito:

```groovy
def serviceChanged() {
    if (currentBuild.previousBuild?.result != 'SUCCESS' || !env.GIT_PREVIOUS_SUCCESSFUL_COMMIT) {
        return true
    }
    return 0 != sh(returnStatus: true, script: '''
        git diff --quiet $GIT_PREVIOUS_SUCCESSFUL_COMMIT $GIT_COMMIT -- $DIR project-2-source/environments \\
            project-2-source/stack/gateway.yml project-2-source/stack/$SERVICE.yml project-2-source/stack/$SERVICE-init.yml \\
            project-2-source/env.sh project-2-source/deploy.sh project-2-source/smoke.sh ...
    ''')
}
```

- Compara com o último build que passou, e não só com o último commit. Assim não perde alterações quando um push traz vários commits.
- `git diff --quiet` devolve 0 se nada mudou, 1 se mudou e outro valor em caso de erro. Só o 0 evita o build.
- Se o build anterior falhou ou ficou UNSTABLE, repete sempre. Sem isso, um commit noutro serviço dava um build verde e escondia a falha.
- Um build pedido à mão corre sempre (`triggeredBy 'UserIdCause'`).

### Gates

```groovy
qualityGates: [[threshold: 1, type: 'NEW', criticality: 'UNSTABLE']])
```

Na análise estática, só contam os problemas novos: os que já existiam não bloqueiam, mas não podem aumentar. Na cobertura e na mutação, os limites estão logo abaixo dos valores medidos, para impedir que desçam.

A etapa de deploy só corre com o build limpo:

```groovy
expression { currentBuild.currentResult == 'SUCCESS' }
```

### Implantar num ambiente

```groovy
def deploy(String target) {
    lock("lms-${target}") {
        withCredentials([file(credentialsId: "lms-${target}-secrets", variable: 'SECRETS_FILE')]) {
            sh "project-2-source/deploy.sh ${target} \$SERVICE \$IMAGE \$GIT_COMMIT"
        }
    }
}
```

- `lock` impede que os dois jobs alterem o mesmo ambiente ao mesmo tempo.
- Cada ambiente tem a sua credencial, por isso um deploy em staging nunca recebe os segredos de prod.
- `withCredentials` coloca o ficheiro de segredos numa pasta temporária e apaga-o no fim. `env.sh` já lia `SECRETS_FILE`.

### Aprovação dos utilizadores

A biblioteca segue de staging para prod sem intervenção. Nos utilizadores, o build envia um email e espera:

```groovy
options { timeout(time: 1, unit: 'DAYS') }
input {
    message 'Deploy the users service to production?'
    ok 'Deploy'
    submitterParameter 'APPROVER'
}
```

| Resposta | Efeito |
|---|---|
| Aprovar | Implanta em prod; o nome de quem aprovou fica na descrição do build |
| Rejeitar | O build termina como ABORTED; prod não muda; o log indica quem rejeitou |
| Nenhuma num dia | O mesmo que rejeitar, por expiração |

- O email leva a ligação para o serviço em staging, para experimentar antes de decidir, e outra para aprovar ou rejeitar.
- A espera ocorre fora do `lock`, por isso não bloqueia os deploys da biblioteca. Ocupa, no entanto, um executor do Jenkins, e os builds seguintes da `main` dos utilizadores esperam pela decisão.
- Os smoke tests da biblioteca precisam dos utilizadores no mesmo ambiente. No primeiro lançamento, os utilizadores têm de ser aprovados antes de a biblioteca chegar a prod.

### Contratos

A biblioteca (consumidor) declara o que usa dos utilizadores (fornecedor), com Pact.

| Decisão | Porquê | Custo |
|---|---|---|
| Contratos no git, em `contracts/` | A versão do contrato é o commit; não há mais um serviço para manter | Só funciona porque os dois serviços partilham o repositório |
| Sem Pact Broker | `contracts.sh` responde à mesma pergunta que o `can-i-deploy`: esta versão é compatível com a que está no ambiente? | Volta a compilar o fornecedor em cada verificação, em vez de consultar um resultado guardado |
| Verificar contra a versão implantada, e não contra a última | Os serviços são implantados em separado, e prod pode ter uma versão antiga do outro | O outro serviço tem de ser implantado primeiro quando a mudança depende dele |
| Só os campos que a biblioteca lê | Os utilizadores podem acrescentar campos sem quebrar nada | |

O contrato REST cobre 8 interações:

| Pedido | Casos |
|---|---|
| `POST /api/public/register` | 200, 409, 400 com `details` |
| `GET /api/users/me` | 200, 401 |
| `PATCH /api/users/me` | 200, 409, 400 com `details` |

O formato do token é um segundo contrato, do tipo mensagem: o token chega à biblioteca pelo cliente, e não por uma chamada entre os serviços. Exige `sub` no formato `id,username` e o papel em `roles`.

1. **Consumidor:** `UsersContractIntegrationTest` corre o `AuthServiceClient` real contra um servidor simulado do Pact, que escreve o contrato. `TokenContractIntegrationTest` faz o mesmo com o código que lê o token.
2. **Fornecedor:** `LibraryContractIntegrationTest` repete os pedidos no serviço de utilizadores, com base de dados e segurança reais. Os estados, como "a reader is logged in", criam os dados e devolvem um token válido.
3. **Contrato atualizado:** o pipeline da biblioteca falha se os testes gerarem um contrato diferente do que está no commit.
4. **Gate:** nos dois pipelines, `contracts.sh` corre antes de cada deploy em dev, staging e prod, dentro do mesmo `lock`. Assim o outro serviço não muda entre a verificação e o deploy.

`contracts.sh` lê o commit do outro serviço na imagem que o Swarm tem implantada. Junta depois o código dos utilizadores de um commit com os contratos da biblioteca do outro, e corre a verificação. Se não conseguir verificar, também bloqueia.

Um contrato não garante o comportamento completo nem que as chaves dos JWT coincidem: isso continua a cargo dos smoke tests.

### Registo de imagens

[publish.sh](../../project-2-source/publish.sh) constrói a imagem, publica-a e devolve a referência completa, que segue por dev, staging e prod:

```
ghcr.io/acacoutinho/lms-users:<commit>@sha256:<digest>
```

- **Tags que não se reescrevem:** se o registo já tem a tag do commit, `publish.sh` usa essa imagem e não constrói outra. É uma regra do script: o registo não impede que alguém a substitua à mão, mas o deploy por digest não seria afetado.
- **Pull no destino:** `deploy.sh` obtém a imagem do registo antes de mexer no ambiente. Se o digest não existir ou o registo não responder, falha sem alterar nada.
- **Credenciais:** o token está no Jenkins (`lms-registry`). Entra no `docker login` pelo stdin, numa pasta do build que é apagada a seguir.
- **Swarm sem token:** usa a cópia local que `deploy.sh` obteve. Com mais do que uma máquina, seria preciso `--with-registry-auth`.
- **Rastreio:** o commit está na tag, na label `org.opencontainers.image.revision` e em `APP_COMMIT`.

| Alternativa | Porque não |
|---|---|
| Registo próprio em `illu` | Perdia-se com a máquina e exigia manter TLS, contas e espaço |
| Docker Hub | Mais uma conta; o código já está no GitHub |

### `deploy.sh`

[deploy.sh](../../project-2-source/deploy.sh) aplica a stack, espera pelo resultado e verifica-o:

| Passo | Verifica |
|---|---|
| `initialized` | O job do esquema termina. Se falhar, as instâncias não chegam a ser alteradas |
| `settled` no proxy | Se a configuração do proxy mudou, o novo está saudável. Se não ficar, o deploy falha e as instâncias não são alteradas |
| `canary` | A versão nova responde bem a 10% e a 50% dos pedidos. Se falhar, as instâncias não chegam a ser alteradas |
| `settled` | O Swarm acabou a troca e todas as instâncias estão saudáveis |
| Imagem do serviço | É a pedida. Se não for, o Swarm reverteu |
| `right_commit` | Cada instância responde com o commit pedido |
| `smoke.sh` | O serviço funciona através do proxy |

Se o canary falhar, não há rollback a fazer: basta retirá-lo. Depois dele, o rollback tem duas origens. O Swarm reverte uma versão que não fica saudável; `deploy.sh` reverte, com `docker service rollback`, uma versão saudável que falha o commit ou os smoke tests. Nos dois casos o script mostra os logs e termina com erro, o que falha o build.

### `smoke.sh`

[smoke.sh](../../project-2-source/smoke.sh) confirma o essencial em segundos:

1. O serviço está saudável e publica a sua API.
2. Um pedido sem token é recusado com 401.
3. O login funciona.
4. Um pedido com o token é aceite com 200.
5. Ao implantar os utilizadores, a biblioteca também aceita o token.

O último passo nasceu de um teste: uma versão dos utilizadores a assinar com outra chave passava em todos os seus testes, e só a biblioteca falhava.

A password segue pelo stdin do `curl` e o token por um here-document, para não aparecerem na lista de processos.

### Utilizadores alinhados com a biblioteca

O `pom.xml` dos utilizadores recebeu os mesmos plugins: Surefire (unitários), Failsafe (pasta `integration/`), JaCoCo, PIT, PMD e SpotBugs. A mutação usa só os testes unitários, porque repetir testes que arrancam o Spring para cada mutante demoraria demasiado.

## 9. Testes e resultados

### Testes automáticos

| Conjunto | Resultado |
|---|---|
| Utilizadores, H2 | 44 unitários (1 ignorado) e 30 de integração (1 ignorado), 9 deles de contrato, sem falhas |
| Biblioteca, H2 | 314 unitários (5 ignorados) e 122 de integração e sistema (4 ignorados), 9 deles de contrato, sem falhas |
| Biblioteca, PostgreSQL | 391 sem os de sistema (9 ignorados) e 16 de sistema, sem falhas |

Testes acrescentados e o que protegem:

| Teste | Protege |
|---|---|
| `BookRepositoryIntegrationTest.searchesIgnoreCase` | Pesquisas iguais nas duas bases de dados |
| `LendingRepositoryIntegrationTest.testGetAvgLendingDurationByIsbn` | Média de duração e o caso sem empréstimos |
| `LendingRepositoryIntegrationTest.testGenreStatisticsByMonth` | Estatísticas por mês |
| `LMSUsersIntegrationTest` | Saúde pública, restante Actuator protegido, commit visível |
| `UserBootstrapperTest` | A password configurada substitui a pública |

Valores medidos em 2026-12-26, que servem de base aos gates:

| Serviço | Linhas | Ramos | Mutantes mortos | PMD | SpotBugs |
|---|---|---|---|---|---|
| Biblioteca | 76% | 22% | 15% | 59 | 188 |
| Utilizadores | 64% | 19% | 13% | 23 | 45 |

### Verificações em Swarm

Num Mac, num Swarm isolado de um nó, em 2026-12-26. A carga foram 8 clientes a ler livros através do proxy.

| Situação | Resultado |
|---|---|
| Atualizar a biblioteca em staging com carga | 0 falhas em 19 183 pedidos; p95 de 9 ms, máximo de 213 ms; 63 s |
| Versão que nunca fica saudável, com carga | O Swarm reverte; 0 falhas em 19 355 pedidos; 62 s |
| Versão cujas instâncias terminam no arranque | O Swarm reverte; 55 s |
| Versão cujo job de inicialização falha | As instâncias não são alteradas; 33 s |
| Versão saudável que falha os smoke tests | `deploy.sh` reverte; 110 s |
| Matar uma instância com carga | 0 falhas em 5 451 pedidos; 2 instâncias saudáveis de novo em 12 s |
| Implantar só a biblioteca | Utilizadores não reiniciados |
| Parar e recriar dev | 43 s; os dados mantêm-se |
| Passar prod do Compose para o Swarm | Uma conta criada antes continua a funcionar |
| Token de dev usado em prod | 401 |
| Segredos em `docker inspect` e logs | Nenhum encontrado |

Cada medição foi feita uma vez, com a carga gerada na mesma máquina. Não substitui as campanhas.

Passagem de `illu` para Swarm, a partir da `main`, com o commit `19bf3df`:

| Build | Resultado |
|---|---|
| `lms-users/main` #3 e `lms-library/main` #2 | Falham em staging: os contentores do Compose ainda corriam e a rede `lms-staging_default` já existia. Nenhum serviço criado; prod não tentado |
| `lms-users/main` #4 | Passa em 4 min 25 s, incluindo a espera pela aprovação, que fica registada |
| `lms-library/main` #3 | Passa em 5 min 42 s; contratos compatíveis em dev, staging e prod |
| Smoke tests nos três ambientes | Passam nos dois serviços |

### Verificações do canary

Num Mac, em 2026-12-26, com staging e prod a correr ao mesmo tempo, 2 instâncias por serviço e um cliente a fazer pedidos seguidos. A primeira e a segunda linhas usaram 300 pedidos por passo; as outras, 100.

| Situação | Resultado |
|---|---|
| Biblioteca, versão boa | Promovida em 214 s. A 10%: 162 de 1 582 pedidos foram para o canary; a 50%: 738 de 1 472. 0 erros nas duas versões |
| Biblioteca que passa os smoke tests mas responde 500 a parte dos pedidos | Revogada no passo de 10%: 6 erros em 161 pedidos ao canary. As instâncias atuais não mudaram; 88 s |
| Utilizadores, versão boa | Promovida em 130 s; 0 falhas em 2 548 pedidos do cliente |
| Versão que nunca fica saudável | Nunca recebeu pedidos; 0 falhas em 452; 20 s, com um health check encurtado para o teste |
| Canary morto a 50% | Revogado; 0 falhas em 1 317 pedidos do cliente, porque o proxy repete na versão atual os que não chegaram ao canary. Esses demoraram cerca de 0,5 s. Com mais carga há falhas: ver [Falhas, atualização e rollback](#falhas-atualização-e-rollback) |
| Imagem com o commit errado | Recusada antes de receber pedidos |
| Deploy interrompido (SIGTERM) a 10% | Canary retirado; 0 falhas em 1 103 pedidos |
| Deploy morto (SIGKILL) a 10% | O canary fica; o deploy seguinte retira-o. 0 falhas em 841 pedidos |

Na primeira medição, 1 dos 4 223 pedidos do cliente ficou sem ligação, antes de o canary existir. Repetindo só `docker stack deploy`, o erro volta a aparecer a partir do Mac e não a partir de um contentor na rede da máquina Linux (0 em 722). Aponta para o encaminhamento de portas do Docker Desktop: em `illu` não apareceu.

Primeiro lançamento com canary em `illu`, pelos pipelines da `main`, com o commit `45d1952`. Medido a partir de outra máquina, com cerca de 2 pedidos por segundo a cada porta:

| Serviço | Primeira resposta da versão nova | Última da antiga | Falhas nesse intervalo |
|---|---|---|---|
| Utilizadores, staging | 18:51:55 | 18:54:23 | 0 |
| Biblioteca, staging | 18:56:59 | 18:59:16 | 0 |
| Biblioteca, prod | 19:01:54 | 19:04:05 | 0 |

- A versão nova respondeu a 12% a 14% dos pedidos no minuto do primeiro passo e a 46% a 50% no do segundo. São minutos inteiros, que não coincidem exatamente com os passos.
- Os utilizadores também chegaram a prod, sem medição do canary.
- **Houve uma interrupção de cerca de 5 s em cada ambiente** (18:51:10 em staging, 18:56:28 em prod), antes do canary: o `gateway.yml` mudou e o Swarm parou o proxy antigo antes de arrancar o novo. Perderam-se 8 a 9 pedidos por porta. Corrigido depois; ver a tabela seguinte.

A revogação em `illu` está nas [evidências](evidencias.md#42-revogação-automática).

Substituição do proxy, num Mac, em staging, só com os utilizadores implantados. Os pedidos partiram de contentores na rede da máquina Linux:

| Situação | Resultado |
|---|---|
| Antes da correção | 10 falhas em 1 483 pedidos |
| Da configuração antiga para a corrigida | 0 falhas em 2 520 pedidos, com ligações novas e reutilizadas |
| Outra mudança, já com a correção | 0 falhas em 2 512 pedidos |
| Proxy que termina no arranque, duas vezes seguidas, e proxy que nunca fica saudável | O deploy falha e o antigo continua; 0 falhas em 2 141 pedidos, incluindo o deploy seguinte |
| Proxy e versão nova no mesmo deploy | Canary e atualização completos; 0 falhas em 4 428 pedidos |

Confirmado em `illu` no lançamento do commit `1a06dbe`, que foi o que levou esta correção a staging e prod. Medido a partir de outra máquina, com cerca de 2 pedidos por segundo a cada porta, das 19:33 às 19:53:

| Serviço | Primeira resposta da versão nova | Última da antiga | Falhas na medição toda |
|---|---|---|---|
| Utilizadores, staging | 19:40:30 | 19:42:54 | 0 em 2 416 |
| Biblioteca, staging | 19:45:39 | 19:48:06 | 0 em 2 416 |
| Utilizadores, prod | 19:46:06 | 19:48:12 | 0 em 2 416 |
| Biblioteca, prod | 19:50:35 | 19:52:50 | 0 em 2 416 |

A medição inclui a troca do proxy em cada ambiente, o canary e a atualização das instâncias. No lançamento anterior, a mesma troca custou 8 a 9 pedidos por porta.

### Verificações em Compose

Feitas antes da passagem para Swarm.


| Verificação | Resultado |
|---|---|
| Criar um autor com fotografia | Visível nas duas instâncias |
| Mudar a password | A nova funciona nas duas instâncias; a antiga em nenhuma |
| Parar uma instância com tráfego | 1 a 3 pedidos perdidos em cerca de 200 a 950 |
| Parar as duas de utilizadores | Leitor conhecido lê (200); registo recusado (503) |
| Token de um ambiente usado noutro | 401 |
| Leitor criado em staging | Não existe em dev nem em prod |
| Proxy de cada ambiente | Só usou instâncias suas |
| Segredos em `docker inspect` e logs | Nenhum encontrado |
| Implantar só a biblioteca | Utilizadores não reiniciados; dados mantidos |
| Apagar e recriar staging | 23 s; prod e dev sem alterações |
| Memória dos três em repouso | Cerca de 3,5 GB |

Verificações do `deploy.sh`, em dev:

| Situação | Resultado |
|---|---|
| Primeiro deploy e nova versão | Passa; o outro serviço não é reiniciado |
| Imagem que não arranca | Falha e repõe a versão anterior |
| Imagem com o commit errado | Falha e repõe a versão anterior |
| Utilizadores a assinar com outra chave | O smoke test falha e repõe a versão anterior |

Verificações do `contracts.sh`, num Mac, com contentores que só indicam o commit "implantado":

| Situação | Resultado |
|---|---|
| Os dois serviços na versão atual, nos dois sentidos | Compatível |
| Utilizadores mudam `fullName` para `name` no JSON | Bloqueia: `missing the following keys: fullName` |
| Utilizadores tiram o id do `sub` do token | Bloqueia: `Expected 'ana@mail.pt' to match '\d+,.+'` |
| Biblioteca passa a exigir o campo `role` | Bloqueia: `missing the following keys: role` |
| Biblioteca implantada anterior aos contratos | Usa os contratos atuais |
| Utilizadores implantados anteriores aos contratos | Bloqueia e pede para os implantar primeiro |
| Commit implantado desconhecido | Bloqueia |
| Outro serviço ainda não implantado | Passa, sem nada para verificar |

Verificações do registo, num Mac, com um registo local com password e uma stack de teste:

| Situação | Resultado |
|---|---|
| Publicar sem login | Falha |
| Publicar duas vezes o mesmo commit | A segunda não constrói e devolve o mesmo digest |
| Apagar as cópias locais e implantar os dois serviços | A imagem vem do registo; todas as instâncias usam o digest pedido |
| Digest que não existe | Falha antes de alterar o serviço |
| Versão com o commit errado | Volta ao digest anterior |
| Matar uma instância, sem credenciais no Swarm | 2 instâncias saudáveis em 10 s |

No Jenkins, com o registo do GitHub: ver as [evidências](evidencias.md#14-contratos).

Verificações em `illu`, com o commit `8822096`:

| Verificação | Resultado |
|---|---|
| `lms-users/dev` #2, do build ao deploy em dev | Passa em 3 min 8 s |
| `lms-library/dev` #3, do build ao deploy em dev | Passa em 3 min 27 s, com os dois jobs em simultâneo |
| Pipeline sem a credencial `lms-dev-secrets` | Falha na etapa DEV, antes de criar contentores |
| Smoke tests a partir de outra máquina (portas 8180 e 8184) | Passam; os dois serviços indicam o commit certo |
| Aplicações do Projeto 1 (8081 e 8082) | Continuam a responder |

Etapas de staging e prod, num Mac, com `deploy.sh` e 2 instâncias por serviço:

| Verificação | Resultado |
|---|---|
| Utilizadores e biblioteca em staging e prod, com os dois ambientes em simultâneo | Os quatro deploys passam |
| Biblioteca com o commit errado em staging | Falha e repõe a versão anterior nas duas instâncias |

Primeiro lançamento a partir da `main`, em `illu`, com o commit `e000fc3`:

| Verificação | Resultado |
|---|---|
| `lms-users/main` #2 | Passa em 5 min 6 s, incluindo a espera pela aprovação |
| `lms-library/main` #1 | Passa em 5 min 50 s; chega a prod sem aprovação |
| Pedido de aprovação | Email enviado; aprovação registada na descrição do build |
| Os dois jobs a chegar a prod ao mesmo tempo | A biblioteca esperou pelo `lock` dos utilizadores |
| Smoke tests em staging e prod a partir de outra máquina | Passam nos dois serviços |

O contrato incompatível, a rejeição e o rollback em prod foram provados depois, e estão nas [evidências](evidencias.md). A expiração não foi testada.

São verificações pontuais, não campanhas. As campanhas seguem o [protocolo de medição](protocolo-medicao.md), e os resultados estão no [relatório](relatorio.md#34-testes-de-carga).

## 10. Limitações

| Limitação | Consequência | O que fazer |
|---|---|---|
| Uma só máquina | Se `illu` falhar, falha tudo, incluindo o Jenkins | Assumir no relatório |
| Uma instância de cada base de dados e do proxy | São pontos únicos de falha | Assumir no relatório |
| Um só nó no Swarm | Protege contra a falha de uma instância, não da máquina | Assumir no relatório |
| Traefik acede a `docker.sock` | Na prática, controla o Docker da máquina, mesmo com `:ro` | Aceitar, ou usar um proxy da API do Docker |
| Números de leitor e de empréstimo calculados com "último + 1" | Dois pedidos simultâneos podem colidir | Medir; usar uma sequência se ocorrer |
| Durante um rollout há duas versões sobre o mesmo esquema | Uma alteração incompatível quebra a versão antiga e o rollback | Só alterações compatíveis com a versão anterior |
| Tráfego sem HTTPS | Tokens e passwords passam em claro para lá do Tailscale | Manter o acesso só pelo Tailscale, ou configurar TLS |
| O canary e o rollback só atuam durante o deploy | Uma versão que falhe mais tarde não é revertida | Repor à mão com `docker service rollback` ou, se o serviço foi escalado depois, com `deploy.sh` e a imagem anterior |
| O canary só mede respostas 5xx e os smoke tests | Um erro de lógica que responda 200 passa | Cobrir com testes; alargar os smoke tests |
| Os pedidos gerados no canary são só de leitura, num endpoint | Um erro noutro endpoint só é visto com tráfego real | Variar os pedidos nas campanhas de carga |
| O job de inicialização altera o esquema antes do canary | Revogar o canary não desfaz o esquema | Só alterações compatíveis com a versão anterior |
| O ficheiro dos pesos está dentro de um só proxy | Não serve para vários nós ou proxies | Assumir; um só nó |
| O deploy precisa do registo do GitHub | Com ele em baixo não há versões novas; as que estão a correr continuam | Aceitar |
| O deploy repõe o número inicial de instâncias e `scale.sh` para enquanto ele dura | Num pico, há menos capacidade durante o deploy | Não implantar em picos |
| Um canary que deixa de responder só é visto pelo health check | Demora cerca de 40 s; até lá, a sua parte dos pedidos espera | Intervalo menor, com mais falsos alarmes |
| Uma instância que deixa de responder só é retirada após 3 verificações falhadas | Alguns pedidos esperam 10 s e falham, durante cerca de 40 s | Intervalo menor, com mais falsos alarmes em picos |
| `scale.sh` reage, não prevê | Num pico brusco, os pedidos são lentos até as instâncias novas estarem prontas e quentes | Mais instâncias iniciais, ou um `TARGET` mais baixo |

## 11. Release por feature flag

O deploy põe a versão a correr; a flag decide quem vê a funcionalidade. O mesmo mecanismo serve o dark launch, o kill switch e o acesso beta.

A funcionalidade é nova e só de leitura: livros do mesmo autor ou do mesmo género de outro (`GET /api/books/<isbn>/related`). Desligá-la não deixa dados por corrigir.

```mermaid
stateDiagram-v2
    [*] --> OFF
    OFF --> DARK: medir sem mostrar
    DARK --> BETA: sem erros e rápida
    BETA --> ON: aceite pelos utilizadores beta
    DARK --> OFF: kill switch
    BETA --> OFF: kill switch
    ON --> OFF: kill switch
```

O diagrama mostra o percurso previsto. O sistema aceita qualquer mudança: passar de um estado ao seguinte é uma decisão de quem lança, com base nas medições.

### Decisões

| Decisão | Porquê | Custo |
|---|---|---|
| Estado na base de dados da biblioteca | Todas as instâncias o veem no pedido seguinte, sem reiniciar | Uma consulta por chave primária em cada uso |
| Um só mecanismo com quatro estados | Uma funcionalidade está sempre num só estado; flags separadas permitiam combinações sem sentido | |
| Sem linha na tabela, está desligada | Uma versão nova nunca expõe nada por ter sido implantada | |
| Nomes das flags no código, estado fora dele | Uma flag que não existe responde 404, em vez de ser criada por engano | Uma flag nova exige um deploy |
| 404 a quem não está incluído | Não revela que a funcionalidade existe | Quem conhece o endereço distingue-o de um que não existe, que responde 403 |
| Fora da documentação pública da API | O Swagger não pede login | Mostrá-la quando estiver ligada para todos |
| Só bibliotecários e administradores mudam a flag | O registo público só cria leitores | Não há uma conta só para operações |
| Usernames na lista beta | São o que o operador conhece | Se um utilizador mudar de username, sai da lista |
| A lista mantém-se ao desligar | Voltar a beta não obriga a escrevê-la de novo | |
| Sem biblioteca externa (Unleash, FF4J) | Uma flag não justifica mais um serviço | Sem percentagens nem regras; mudar se houver muitas flags |

### Dark launch

Cada consulta a um livro pede também os relacionados, com o resultado deitado fora. São pedidos reais, com os dados de produção, sem que ninguém veja a funcionalidade.

```java
new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(100), new ThreadPoolExecutor.DiscardPolicy());
```

- Corre noutra thread, depois de o pedido seguir o seu caminho: um erro ou uma demora não chegam ao leitor.
- Com uma thread e uma fila de 100, o trabalho extra é limitado. Se não houver capacidade, saltam-se medições, não pedidos.
- Partilha a base de dados e o processador com os pedidos reais: uma consulta muito pesada ainda os podia atrasar. O kill switch também a para.

### Kill switch

`./feature.sh prod off`, ou o job do Jenkins. Não há imagem nova, nem deploy, nem instâncias reiniciadas. O job não espera pelo `lock` dos deploys: desligar não pode ficar à espera que um deploy acabe.

Se a base de dados ou o serviço de utilizadores estiverem em baixo, a flag não se consegue mudar. No primeiro caso, a funcionalidade também não funciona.

### Acesso beta

| | Critério |
|---|---|
| Inclusão | Username na lista, dado pelo operador |
| Exclusão | Todos os outros, incluindo bibliotecários |
| Métricas | Usos, erros, respostas vazias e tempos (p50, p95), por estado, com `feature.sh report` |

| Alternativa | Porque não |
|---|---|
| Release gradual por percentagem | O canary já expõe versões a 10% e 50% do tráfego, mas por pedido: o mesmo leitor via e deixava de ver a funcionalidade |
| A/B | Compara duas variantes com significado estatístico; não há utilizadores suficientes para concluir nada |

Limites das conclusões: os utilizadores beta são escolhidos, não sorteados, por isso não representam os restantes. As métricas dizem se funciona e com que rapidez, não se é útil.

### Auditoria e medição

A base de dados guarda quem fez a última mudança e quando. O log guarda todas, só com o id da conta. Cada uso escreve uma linha, sem dados do utilizador:

```
feature=related-books state=BETA outcome=ok books=5 us=1234
```

`outcome` é `ok`, `error` ou `hidden` (pedido de quem não está incluído). `feature.sh report` junta as linhas de todas as instâncias. Os logs perdem-se quando o Swarm remove os contentores antigos: guardar o relatório antes do deploy seguinte.

### Retirar a flag

Quando a funcionalidade ficar ligada para todos sem problemas: mover a consulta para `BookRepository`, tirar as verificações de `RelatedBooksService`, retirar o `@Hidden` e apagar o nome em `FeatureService`. Uma flag esquecida é código por testar e um interruptor que alguém pode ligar por engano.

### Verificações

Num Mac, em Swarm, em staging com 2 instâncias, em 2026-12-27. Leitores: `manuel@gmail.com`, na lista beta, e `joao@gmail.com`, fora dela; 6 pedidos de cada um depois de cada mudança.

| Situação | Resultado |
|---|---|
| Implantar a versão com a flag sobre a anterior | Promovida pelo canary, 0 erros; a funcionalidade começa desligada |
| `dark` | 404 para os dois |
| `beta manuel@gmail.com` | 200 para o Manuel, 404 para o João |
| `on` | 200 para os dois |
| `off`, a partir de `on` e de `beta` | 404 para os dois |
| `beta` sem utilizadores, depois de `off` | A lista anterior mantém-se |
| Instâncias, antes e depois de todas as mudanças | As mesmas: nenhuma foi reiniciada |
| Consultas a livros durante as mudanças | 592 com 200 e 1 sem resposta |
| Estado inválido, ou username com aspas | Recusado sem alterar nada |

O pedido sem resposta e um login que esgotou os 10 s coincidiram com suspensões do Mac, que é a causa provável. O estado `dark` foi por isso repetido à parte, sem falhas.

Efeito do dark launch nas consultas a um livro, 300 pedidos seguidos de cada vez:

| Flag | p50 | p95 | Falhas |
|---|---|---|---|
| `off` | 1,7 ms | 2,4 ms | 0 |
| `dark` | 1,3 ms | 2,1 ms | 0 |
| `off` | 1,0 ms | 1,4 ms | 0 |

As 300 consultas geraram 300 execuções às escuras, sem erros, com p50 de 0,5 ms e p95 de 1,0 ms. A diferença entre as duas medições com `off` é maior do que a que as separa de `dark`: não se vê efeito, mas são só 10 livros e um cliente. Repetir na campanha de carga.

Dois problemas encontrados e corrigidos durante os testes:

- Cada pedido de quem não está incluído escrevia no log uma stack trace de cerca de 130 linhas. Passou a ser uma linha.
- `docker service logs` bloqueava com muitas linhas. O relatório lê os logs de cada contentor.

Testes automáticos: `FeatureFlagTest` (quem vê em cada estado), `RelatedBooksServiceTest` (o dark launch só corre em `dark`, e uma falha não para os seguintes), `FeatureApiSystemTest` (os quatro estados pela API, permissões e documentação pública) e a consulta em `BookRepositoryIntegrationTest`, também em PostgreSQL.

Em prod, os estados foram percorridos com o job `lms-feature`: ver as [evidências](evidencias.md#43-e-44-feature-flag-em-prod).

## 12. Carga e escala

O que se mede, com que carga e com que critérios está no [protocolo de medição](protocolo-medicao.md). Aqui ficam as decisões e o que os testes no Mac mostraram.

| Ficheiro | Função |
|---|---|
| [load.sh](../../project-2-source/load.sh) | Um ensaio: carrega os dados, envia a carga com o k6 e guarda condições, dados em bruto e resumo |
| [scale.sh](../../project-2-source/scale.sh) | Ajusta o número de instâncias à procura |
| [campaign.sh](../../project-2-source/campaign.sh) | Repete ensaios: `capacity`, `load`, `elasticity`, `failure`, `update` e `rollback` |
| [Jenkinsfile.load](../../project-2-source/Jenkinsfile.load) | Corre uma campanha no Jenkins, com o `lock` de staging, e arquiva os resultados |

### Decisões

| Decisão | Porquê | Custo |
|---|---|---|
| k6, em contentor | Ritmo fixo de pedidos, critérios de aceitação no próprio script, nada a instalar | Mais uma imagem |
| Escalar pelos pedidos por segundo, lidos do proxy | Relaciona-se diretamente com a capacidade medida, e a métrica já existia | Se a mistura de pedidos mudar, a capacidade medida deixa de servir |
| Não escalar pelo CPU | Ao arrancar, o Java gasta muito CPU sem servir pedidos | |
| Uma só capacidade por serviço, medida | Procura normal, pico e número de instâncias derivam todos dela | Tem de ser medida em cada máquina |
| 70% da capacidade por instância | A margem cobre o tempo de arranque da instância seguinte | Mais instâncias do que o mínimo |
| Subir logo, descer só ao fim de 1 minuto | Faltar capacidade prejudica os utilizadores; sobrar custa pouco | |
| Sem capacidade definida, não escala | Um valor inventado escalava mal em silêncio | Exige uma campanha antes |

`instâncias = arredondar para cima (pedidos por segundo / (capacidade × 70%))`, entre o número inicial e `MAX_REPLICAS`.

Se as instâncias já estiverem no limite, os pedidos servidos ficam abaixo da procura real e a fórmula pediria instâncias a menos. Nesse caso, o script duplica-as.

### O que os testes obrigaram a mudar

| Problema | Correção |
|---|---|
| Uma instância sem limite de CPU usava a máquina toda | Limite de 1 CPU |
| As instâncias novas quase não recebiam pedidos: com 4, as antigas ficavam a 80% e 71% de CPU e as novas a 18% e 9%. O proxy reutiliza as ligações, e o Swarm só escolhe a instância numa ligação nova | O Tomcat fecha cada ligação ao fim de 10 pedidos, em vez de 100. Passaram a ficar entre 43% e 52% |
| Depois de escalar, `docker service rollback` só repõe o número de instâncias: o Swarm guarda um único estado anterior | `scale.sh` não faz nada durante um deploy. Confirmado com os dois a correr ao mesmo tempo |
| Uma instância acabada de arrancar falhava ritmos que aguenta depois de aquecer | Um ritmo só conta como falhado à segunda vez |

### Resultados no Mac

Em 2026-12-27, num Swarm de um nó com 10 CPUs. São ensaios curtos (10 a 20 s de medição, 120 s na elasticidade), **uma repetição cada**: servem para testar os scripts, não para tirar conclusões. Os valores de `illu` estão no [relatório](relatorio.md#34-testes-de-carga).

Capacidade de uma instância com 1 CPU: utilizadores, 60 pedidos/s (falha a 70), porque cada login custa cerca de 60 ms de processador; biblioteca, 1 400 (falha a 1 600). A da biblioteca foi medida antes de mudar as ligações e de repetir os ritmos falhados.

Pico de 180 pedidos/s nos utilizadores, já com as ligações corrigidas:

| Instâncias | Pedidos/s servidos | Face a 2 | p95 | Critérios |
|---:|---:|---:|---:|---|
| 2 | 110 | | 3 790 ms | Falha |
| 3 | 166 | +51% | 2 168 ms | Falha |
| 4 | 180 | +64% | 99 ms | Cumpre |

Elasticidade nos utilizadores, de 60 a 180 pedidos/s e de volta, com verificações de 5 em 5 segundos:

- `scale.sh` subiu de 2 para 3 e para 4 instâncias em 9 s, e voltou a 2 depois do pico. Usou em média 2,9 instâncias.
- Num ensaio anterior, igual mas mais curto, cada instância nova demorou 10 a 15 s a ficar pronta.
- **Não cumpriu os critérios:** p95 de 1 665 ms. A subida demorou 6 s, menos do que as instâncias novas a arrancar e a aquecer. Com 4 instâncias fixas, o ensaio anterior passou.

**Na biblioteca, o limite seguinte é a base de dados.** A 1 000 pedidos por segundo, a base de dados gastou 132% de CPU e as duas instâncias juntas 86%. A tabela `book_authors` não tinha índice em `book_pk`: cada livro lido percorria-a toda. Foi corrigido depois, e os resultados estão no [relatório](relatorio.md#34-testes-de-carga).

### Falhas, atualização e rollback

`campaign.sh` mantém a procura normal, provoca o acontecimento e compara os pedidos antes, durante e depois. Os casos e os critérios estão no [protocolo](protocolo-medicao.md#2-cenários-e-pressupostos).

| Decisão | Porquê | Custo |
|---|---|---|
| Versões novas criadas a partir da imagem em execução, com o mesmo código | Mede a troca, e não uma diferença entre versões | Não testa uma mudança de esquema |
| `hang` com SIGSTOP, além de matar a instância | É o caso que só o health check deteta: o processo existe e as ligações são aceites | |
| `health` entregue ao Swarm sem canary | O canary retinha a versão, e a política de rollback do Swarm não chegava a atuar | Não é o caminho normal de um deploy |
| Cada pedido conta no momento em que foi enviado | Um pedido preso 10 s aparecia como falha depois da recuperação | |
| Um `trap` repõe a versão e as instâncias | Uma campanha interrompida não pode deixar staging avariado | |

Num Mac, em 2026-12-27, em staging com 2 instâncias por serviço. Biblioteca a 100 pedidos/s; utilizadores a 30. **Uma repetição de cada caso** (duas em `canary` antes da correção), com aquecimento de 20 s: servem para testar os scripts, não para tirar conclusões.

| Serviço | Caso | Deteção | Reposição | Falhas durante | p95 antes e durante |
|---|---|---:|---:|---:|---:|
| Biblioteca | `crash` | menos de 1 s | 13 s | 0 em 1 300 | 6,2 e 5,5 ms |
| Biblioteca | `hang` | 38 s | 94 s | 100 em 9 329 (1,07%) | 6,5 e 7,6 ms |
| Biblioteca | `dependency` (30 s sem utilizadores) | | 10 s depois de os arrancar | 0 em 4 800 | 6,8 e 6,6 ms |
| Biblioteca | `same`, atualização com canary | | 225 s no total | 0 em 22 500 | 6,4 e 6,5 ms |
| Biblioteca | `health`, rollback do Swarm | 114 s | 160 s | 0 em 16 000 | 6,2 e 6,3 ms |
| Biblioteca | `canary`, que termina a 50%, antes da correção | 146 s | 151 s | 1 773 em 25 175 (7,04%) | 6,3 e 1 502 ms |
| Biblioteca | `canary`, depois da correção | menos de 1 s | 5 s | 9 em 10 593 (0,08%) | 6,4 e 6,7 ms |
| Biblioteca | `same`, depois da correção | | 230 s no total | 0 em 23 000 | 6,3 e 6,2 ms |
| Utilizadores | `crash` | menos de 1 s | 14 s | 0 em 420 | 69,9 e 63,5 ms |
| Utilizadores | `health`, rollback do Swarm | 114 s | 159 s | 0 em 4 770 | 68,9 e 69,7 ms |

Em `canary`, a deteção e a reposição contam-se desde que o canary termina. Nos outros casos, desde o início.

- **`hang` falha o critério de 1% por pouco.** Os pedidos presos esperam os 10 s do cliente. Depois da deteção não há mais falhas, mas a instância nova só arranca ao fim dos 40 s de `stop_grace_period`, que o processo parado não aproveita. Entretanto há só uma instância.
- **`dependency`:** quem já tinha token não notou nada. O login respondeu 504 e o registo de um leitor 503.
- **`health`:** a versão nunca recebeu pedidos. A deteção demora porque as falhas dos primeiros 90 s não contam (`start-period`); a reposição inclui os 45 s de `monitor`.
- **Campanha interrompida** (SIGTERM) com os utilizadores a 0: a carga parou e as 2 instâncias voltaram.
- **`canary` mostrou um defeito, já corrigido.** Com o canary morto e metade do peso, o proxy tenta até 3 vezes, com 500 ms cada, e cada tentativa pode voltar a calhar no canary: 1 em 8 pedidos falha ao fim de 1,5 s. `deploy.sh` só verificava a saúde no fim do passo, e esse passo passou de 65 para 157 s, porque os seus próprios pedidos também esperam. As duas execuções deram o mesmo (253 e 252 s no total). Agora o canary é vigiado durante o passo.

Outras avarias do canary, com o `deploy.sh` corrigido, no mesmo Mac e uma vez cada:

| Situação | Resultado |
|---|---|
| Responde 500 a tudo, a 10%, com 100 pedidos/s | Revogado a meio do passo, com 9 erros em 291 pedidos |
| Deixa de responder (SIGSTOP), a 10%, sem outra carga | Detetado em cerca de 40 s e revogado |
| Deploy interrompido (SIGTERM) a 10%, com carga | Canary, pesos e pedidos de teste retirados |
| Deploy novo logo a seguir a uma revogação | Antes, podia recusar uma versão boa, por consultar o contentor anterior, ainda a terminar. Agora passa |
