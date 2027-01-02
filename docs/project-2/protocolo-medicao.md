# Protocolo de medição

Escrito em 2026-12-27, antes das campanhas em `illu`. Define o que se mede, como, e quando um resultado conta. Uma alteração depois da primeira campanha fica registada na [última secção](#8-alterações).

**Estado:** as campanhas correram em `illu` entre 2027-01-01 e 2027-01-02. Os resultados estão no [relatório](relatorio.md#34-testes-de-carga).

## 1. Perguntas

| | Pergunta | Requisito | Campanha |
|---|---|---|---|
| P1 | Quantos pedidos por segundo aguenta uma instância? | Base de todas as outras | `capacity` |
| P2 | Num pico, mais instâncias melhoram o desempenho em pelo menos 25%? | NFR 1, ASR-PERF | `load` |
| P3 | O número de instâncias acompanha a procura, a subir e a descer? Quanto tempo demora e quanto poupa? | NFR 2, ASR-ELAST | `elasticity` |
| P4 | O serviço continua a responder durante uma falha, uma atualização e um rollback? | NFR 3, 6 e 7, ASR-AVAIL | `failure`, `update`, `rollback` |

A resposta pode ser "não", ou inconclusiva: regista-se na mesma.

## 2. Cenários e pressupostos

**Pressupostos nossos, por confirmar com o Product Owner.** Se mudarem, mudam os parâmetros e repetem-se as campanhas.

| Tema | Pressuposto | Tipo |
|---|---|---|
| Alta procura (Y) | 1,5 vezes o que as instâncias iniciais aguentam | Expectativa de negócio |
| Procura normal | Metade do que as instâncias iniciais aguentam | Expectativa de negócio |
| "Mais 25% de desempenho" | Débito servido no pico, face às instâncias iniciais fixas; a latência p95 é mostrada ao lado | Expectativa de negócio |
| Latência aceitável | p95 abaixo de 500 ms | Expectativa de negócio |
| Erros aceitáveis | Menos de 1% dos pedidos | Expectativa de negócio |
| Pedidos mais frequentes | Os da secção 4 | Condição do ensaio |
| Duração de um pico | 3 minutos em `load`, 2 em `elasticity` | Condição do ensaio |
| Duração da falha dos utilizadores | 1 minuto sem nenhuma instância | Condição do ensaio |
| Recuperação aceitável | Instâncias repostas em menos de 2 minutos | Expectativa de negócio |
| Limite de recursos | 4 instâncias por serviço, 1 CPU e 768 MB cada | Escolha de implementação |

Y é relativo à capacidade medida, e não um número fixo, porque um valor absoluto não teria sentido sem conhecer a máquina. Quando o Product Owner der um valor, passa-se em `NORMAL_RPS` e `HIGH_RPS`.

| Cenário | Estímulo | Ambiente | Resposta esperada | Medida |
|---|---|---|---|---|
| Pico | A procura passa de normal a Y | Staging, 2 instâncias | O número de instâncias aumenta sem intervenção | p95 abaixo de 500 ms e menos de 1% de erros durante o pico |
| Fim do pico | A procura volta ao normal | Staging, instâncias acrescentadas | As instâncias a mais são retiradas | 2 instâncias de novo, sem erros |
| Instância que termina (`crash`) | SIGKILL a uma instância | Staging, procura normal | A outra responde; o Swarm cria uma nova | Menos de 1% de erros durante a falha; tempo até haver 2 saudáveis |
| Instância que deixa de responder (`hang`) | SIGSTOP a uma instância: aceita ligações e nunca responde | Staging, procura normal | O health check deteta-a e o Swarm substitui-a | Tempo de deteção e de reposição; erros até à deteção |
| Utilizadores em baixo (`dependency`) | 0 instâncias de utilizadores durante 1 minuto | Staging, procura normal na biblioteca | Quem já tem token continua a usar a biblioteca; registos respondem 503 | Menos de 1% de erros na biblioteca; tempo até os utilizadores responderem |
| Atualização (`same`) | Versão nova, com `deploy.sh` | Staging, procura normal | Canary e troca das instâncias sem interrupção | Menos de 1% de erros, e p95 abaixo de 500 ms, durante a transição |
| Versão que nunca fica saudável (`health`) | Entregue ao Swarm sem canary | Staging, procura normal | O Swarm repõe a versão anterior | Tempo de deteção e de reposição; pedidos falhados |
| Versão que avaria com tráfego (`canary`) | O processo termina 90 s depois de arrancar | Staging, procura normal | `deploy.sh` retira o canary; as instâncias atuais não mudam | Tempo até à revogação; pedidos falhados |

## 3. O que se compara

Só muda uma coisa de cada vez.

| Campanha | Base | Alterada | Constante |
|---|---|---|---|
| `load` | 2 instâncias | 3 e 4 instâncias | Imagem, dados, carga, máquina |
| `elasticity` | 2 instâncias fixas (menos recursos) e 4 fixas (mais desempenho) | `scale.sh`, entre 2 e 4 | Imagem, dados, carga, máquina |
| `failure`, `update`, `rollback` | Os pedidos antes do acontecimento | Os pedidos durante e depois, no mesmo ensaio | Código, dados, carga, máquina |

Nas campanhas `update` e `rollback`, as versões novas são criadas pelo script a partir da imagem em execução, com o mesmo código e o mesmo commit. Assim mede-se a troca, e não uma diferença entre versões. As defeituosas mudam uma só coisa: o health check (`health`) ou o tempo de vida do processo (`canary`).

Para comparar duas versões do código, correr a mesma campanha com cada uma implantada em staging; `conditions.txt` regista a imagem.

## 4. Condições

**Ambiente.** Staging em `illu` (8 núcleos, 15 GB, um só nó de Swarm), com 1 CPU e 768 MB por instância. `conditions.txt` regista, em cada ensaio, a máquina, as imagens, os limites e os outros contentores que estavam a correr.

**Dados.** 10 livros de exemplo e mais 5 000, de 500 autores, criados por [seed.sql](../../project-2-source/load/seed.sql). São sempre os mesmos. A carga só lê, por isso não altera os dados entre ensaios.

**Carga.** Gerada pelo k6 2.4.0 ([load.js](../../project-2-source/load/load.js)) em modelo aberto: os pedidos chegam a um ritmo fixo, mesmo que os anteriores não tenham resposta. Com um número fixo de clientes, um serviço lento receberia menos pedidos e pareceria melhor do que é.

| Biblioteca | Parte | | Utilizadores | Parte |
|---|---:|---|---|---:|
| Consultar um livro | 50% | | Ver a própria conta | 80% |
| Procurar por título (cerca de 15 resultados) | 25% | | Login | 20% |
| Pesquisa paginada, 10 por página | 15% | | | |
| Livros de um autor | 10% | | | |

**Gerador.** Corre em `illu`, limitado a 2 CPUs (`LOAD_CPUS=6,7`), para o ensaio ser automático. Os serviços também podem usar esses CPUs. Para medir sem essa interferência, enviar a carga de outra máquina com `TARGET_HOST`; o CPU e a memória não são então recolhidos.

**Durante o ensaio.** Nada é implantado: o job do Jenkins usa o mesmo `lock` dos deploys em staging. A flag `related-books` fica em `off`.

## 5. Procedimento

| | `capacity` | `load` | `elasticity` |
|---|---|---|---|
| Aquecimento | Um ensaio que não conta | 60 s à procura normal | 30 s à procura normal |
| Medição | 60 s por ritmo | 180 s | 300 s: 10% normal, 5% a subir, 40% no pico, 5% a descer, 40% normal |
| Repetições | 1; um ritmo que falha é repetido, e só conta se falhar de novo | 3 | 3 |
| Ordem | Duplica o ritmo até falhar; depois divide o intervalo ao meio, duas vezes | 2, 3, 4 instâncias; na repetição seguinte, ao contrário | `scale.sh`, 2 fixas, 4 fixas |
| Duração, por serviço | Cerca de 20 min | Cerca de 45 min | Cerca de 55 min |

| | `failure` | `update` | `rollback` |
|---|---|---|---|
| Carga | Procura normal, constante | A mesma | A mesma |
| Aquecimento | 60 s | 60 s | 60 s |
| Medição | 300 s, com o acontecimento ao fim de 60 s | 480 s, idem | 420 s, idem |
| Casos | `crash`, `hang` e, na biblioteca, `dependency` | `same` | `health`, `canary` |
| Repetições | 3 de cada caso | 3 | 3 de cada caso |
| Entre ensaios | 2 instâncias saudáveis de novo | Volta à versão inicial | Confirma que ficou a versão inicial |
| Duração, por serviço | Cerca de 1 h; 40 min nos utilizadores | Cerca de 35 min | Cerca de 55 min |

O aquecimento é necessário: nos testes no Mac, uma instância acabada de arrancar, com 1 CPU, servia cerca de 300 pedidos por segundo, e a mesma instância mais de 1 000 depois de aquecer.

1. Correr `capacity` para cada serviço e escrever os valores em `environments/staging.env`. Fazer commit.
2. Correr `load`, `elasticity`, `failure`, `update` e `rollback`.
3. Guardar os resultados e preencher a interpretação.

```bash
./campaign.sh staging library capacity
```

```bash
./campaign.sh staging library load 3
```

```bash
./campaign.sh staging library elasticity 3
```

```bash
./campaign.sh staging library failure 3
```

```bash
./campaign.sh staging library update 3
```

```bash
./campaign.sh staging library rollback 3
```

## 6. Métricas e critérios

| Métrica | De onde vem | Porquê |
|---|---|---|
| Débito (pedidos/s) | k6 | Desempenho no pico |
| p50, p95 e p99 | k6 | A média esconde os pedidos lentos |
| Erros (%) | k6: respostas 4xx, 5xx, ou nenhuma em 10 s | Disponibilidade |
| Pedidos não enviados | k6 | Mostram que o ritmo pedido não foi atingido |
| CPU e memória por contentor | `docker stats`, cerca de 2 em 2 segundos | Recursos e gargalos, incluindo a base de dados |
| Instâncias e decisões | `scale.sh` | Tempo de reação e recursos libertados |
| Erros e latência antes, durante e depois | k6, pelo momento em que cada pedido foi enviado | Efeito do acontecimento e recuperação |
| Segundos com pelo menos um erro | k6 | Distingue uma interrupção curta de erros espalhados |
| Tempo de deteção e de reposição | Estado das instâncias, verificado a cada segundo | Reação do Swarm e do canary |

**Um ensaio passa** com p95 abaixo de 500 ms, menos de 1% de erros e menos de 1% de pedidos não enviados.

**Um ensaio não conta**, e repete-se, se a carga acabar menos de 20 s depois da recuperação, se o k6 não terminar, se houver um deploy a meio, se outra carga aparecer na máquina ou se a máquina suspender. Não se descarta um ensaio por o resultado ser mau.

**Interpretação:**

- Mostrar os três valores e a mediana de cada configuração. Três repetições não chegam para testes estatísticos: uma diferença só se afirma se os intervalos das duas configurações não se sobrepuserem.
- P2: `(débito servido com n instâncias − débito com 2) / débito com 2`.
- P3: tempo entre a decisão e as instâncias prontas; instâncias em média, face a 4 fixas; critérios cumpridos no ensaio todo.
- P4: erros e p95 durante o acontecimento, face aos de antes, e tempos de deteção e de reposição. O resultado do ensaio inteiro (`result`) dilui a falha: conta a linha `during`.
- Ver sempre o CPU da base de dados. Há só uma por serviço: se for ela a saturar, mais instâncias não ajudam.

**Resultados.** Cada ensaio cria uma pasta em `project-2-source/load/results/`:

| Ficheiro | Conteúdo |
|---|---|
| `conditions.txt` | Commit, data, imagens, máquina, parâmetros e resultado |
| `requests.csv.gz` | Em bruto: uma linha por pedido |
| `stats.csv` | Em bruto: CPU e memória por contentor |
| `scale.csv` | Só em `elasticity`: procura, instâncias e decisões |
| `events.csv` | Só em `failure`, `update` e `rollback`: hora de cada acontecimento |
| `phases.csv` | Idem: pedidos, erros e latência antes, durante e depois |
| `deploy.log` | Só quando há deploy: saída de `deploy.sh`, com horas |
| `summary.csv`, `summary.json`, `k6.log` | Resumo e log do k6 |

## 7. Limitações

- **Uma só máquina.** Gerador, serviços, base de dados, dev e prod partilham o processador.
- **Só leituras.** Os números de leitor e de empréstimo calculados com "último + 1" não são postos à prova. Exige um ensaio próprio, com escritas simultâneas.
- **A distribuição dos pedidos é suposta**, não vem de utilização real.
- **As consultas sem paginação ficam de fora**, como listar por género, que devolveria mil livros.
- **Os logins usam a mesma conta**, com o custo real do bcrypt mas sem variedade de dados.
- **`capacity` corre uma vez** e tem um erro até 1/8 do valor em que falhou.
- **As falhas são simuladas** e atingem uma instância, ou todas as dos utilizadores. Não se testa a falha da máquina, da base de dados nem do proxy: são pontos únicos, e com eles em baixo o serviço para.
- **A versão nova tem o mesmo código.** Não se mede uma atualização que mude o esquema da base de dados.

## 8. Alterações

| Data | Alteração | Porquê |
|---|---|---|
| 2026-12-27 | Primeira versão | |
| 2026-12-27 | Campanhas `failure`, `update` e `rollback`, antes de qualquer campanha em `illu` | Respondem a P4 |
| 2027-01-02 | Capacidade da biblioteca de 300 para 400 pedidos por segundo, e com ela a procura normal e o pico (de 900 para 1 200) | Nova campanha `capacity`, depois de duas otimizações em `Book`. Os critérios não mudaram |
| 2027-01-02 | Uma só repetição do pico só com os índices | Era um passo intermédio: a capacidade não tinha subido |
| 2027-01-02 | A campanha `update` da biblioteca tem uma repetição por versão, em vez de 3 | Pára quando o deploy falha, e falhou na primeira |
| 2027-01-02 | `failure` e `rollback` da biblioteca não foram repetidas depois das otimizações | Não mudam a deteção, a substituição nem a revogação |
