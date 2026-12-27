# Protocolo de medição

Escrito em 2026-12-27, antes das campanhas em `illu`. Define o que se mede, como, e quando um resultado conta. Uma alteração depois da primeira campanha fica registada na [última secção](#8-alterações).

**Estado:** os scripts foram testados num Mac. Nenhuma campanha correu ainda em `illu`.

## 1. Perguntas

| | Pergunta | Requisito | Campanha |
|---|---|---|---|
| P1 | Quantos pedidos por segundo aguenta uma instância? | Base de todas as outras | `capacity` |
| P2 | Num pico, mais instâncias melhoram o desempenho em pelo menos 25%? | NFR 1, ASR-PERF | `load` |
| P3 | O número de instâncias acompanha a procura, a subir e a descer? Quanto tempo demora e quanto poupa? | NFR 2, ASR-ELAST | `elasticity` |
| P4 | O serviço continua a responder durante uma falha, uma atualização e um rollback? | NFR 3, 6 e 7, ASR-AVAIL | Por automatizar (secção 7) |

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
| Limite de recursos | 4 instâncias por serviço, 1 CPU e 768 MB cada | Escolha de implementação |

Y é relativo à capacidade medida, e não um número fixo, porque um valor absoluto não teria sentido sem conhecer a máquina. Quando o Product Owner der um valor, passa-se em `NORMAL_RPS` e `HIGH_RPS`.

| Cenário | Estímulo | Ambiente | Resposta esperada | Medida |
|---|---|---|---|---|
| Pico | A procura passa de normal a Y | Staging, 2 instâncias | O número de instâncias aumenta sem intervenção | p95 abaixo de 500 ms e menos de 1% de erros durante o pico |
| Fim do pico | A procura volta ao normal | Staging, instâncias acrescentadas | As instâncias a mais são retiradas | 2 instâncias de novo, sem erros |

## 3. O que se compara

Só muda uma coisa de cada vez.

| Campanha | Base | Alterada | Constante |
|---|---|---|---|
| `load` | 2 instâncias | 3 e 4 instâncias | Imagem, dados, carga, máquina |
| `elasticity` | 2 instâncias fixas (menos recursos) e 4 fixas (mais desempenho) | `scale.sh`, entre 2 e 4 | Imagem, dados, carga, máquina |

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

O aquecimento é necessário: nos testes no Mac, uma instância acabada de arrancar, com 1 CPU, servia cerca de 300 pedidos por segundo, e a mesma instância mais de 1 000 depois de aquecer.

1. Correr `capacity` para cada serviço e escrever os valores em `environments/staging.env`. Fazer commit.
2. Correr `load` e `elasticity`.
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

## 6. Métricas e critérios

| Métrica | De onde vem | Porquê |
|---|---|---|
| Débito (pedidos/s) | k6 | Desempenho no pico |
| p50, p95 e p99 | k6 | A média esconde os pedidos lentos |
| Erros (%) | k6: respostas 4xx, 5xx, ou nenhuma em 10 s | Disponibilidade |
| Pedidos não enviados | k6 | Mostram que o ritmo pedido não foi atingido |
| CPU e memória por contentor | `docker stats`, cerca de 2 em 2 segundos | Recursos e gargalos, incluindo a base de dados |
| Instâncias e decisões | `scale.sh` | Tempo de reação e recursos libertados |

**Um ensaio passa** com p95 abaixo de 500 ms, menos de 1% de erros e menos de 1% de pedidos não enviados.

**Um ensaio não conta**, e repete-se, se o k6 não terminar, se houver um deploy a meio, se outra carga aparecer na máquina ou se a máquina suspender. Não se descarta um ensaio por o resultado ser mau.

**Interpretação:**

- Mostrar os três valores e a mediana de cada configuração. Três repetições não chegam para testes estatísticos: uma diferença só se afirma se os intervalos das duas configurações não se sobrepuserem.
- P2: `(débito servido com n instâncias − débito com 2) / débito com 2`.
- P3: tempo entre a decisão e as instâncias prontas; instâncias em média, face a 4 fixas; critérios cumpridos no ensaio todo.
- Ver sempre o CPU da base de dados. Há só uma por serviço: se for ela a saturar, mais instâncias não ajudam.

**Resultados.** Cada ensaio cria uma pasta em `project-2-source/load/results/`:

| Ficheiro | Conteúdo |
|---|---|
| `conditions.txt` | Commit, data, imagens, máquina, parâmetros e resultado |
| `requests.csv.gz` | Em bruto: uma linha por pedido |
| `stats.csv` | Em bruto: CPU e memória por contentor |
| `scale.csv` | Só em `elasticity`: procura, instâncias e decisões |
| `summary.csv`, `summary.json`, `k6.log` | Resumo e log do k6 |

## 7. Limitações

- **Uma só máquina.** Gerador, serviços, base de dados, dev e prod partilham o processador.
- **Só leituras.** Os números de leitor e de empréstimo calculados com "último + 1" não são postos à prova. Exige um ensaio próprio, com escritas simultâneas.
- **A distribuição dos pedidos é suposta**, não vem de utilização real.
- **As consultas sem paginação ficam de fora**, como listar por género, que devolveria mil livros.
- **Os logins usam a mesma conta**, com o custo real do bcrypt mas sem variedade de dados.
- **`capacity` corre uma vez** e tem um erro até 1/8 do valor em que falhou.
- **Falta automatizar** as campanhas de falha parcial, atualização e rollback, com carga constante (`load.sh` com um ritmo fixo).

## 8. Alterações

| Data | Alteração | Porquê |
|---|---|---|
| 2026-12-27 | Primeira versão | |
