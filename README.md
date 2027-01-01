# Caderno de Arquitetura de Aplicação

Este é um dos cadernos de estudo da [Trilha dos cadernos](https://flaviolovatti.github.io/), que diz por onde começar e onde um continua o outro.

Como organizar o código de uma aplicação, do ponto onde as requisições entram até a forma do projeto inteiro, em Java puro e sem dependências. Cada exemplo tem:

- o **código antes**: o problema acontecendo, sem a técnica;
- o **código depois**: a técnica aplicada, e quando faz sentido a versão com Java atual (records, sealed, pattern matching, lambdas);
- uma **demo executável** (`XxxDemo.java`) que roda os cenários lado a lado e imprime o que acontece;
- uma **página em `docs/`** com simulador interativo, diagramas, limites da técnica, técnicas vizinhas e perguntas de entrevista.

As páginas trazem cópias dos trechos marcados com `// <region>` nos arquivos Java, e o `scripts/check_docs.py` confere que as cópias continuam iguais ao código.

## Os quatro níveis

Estude na ordem: cada nível usa o que o anterior construiu. O [índice](https://flaviolovatti.github.io/arquitetura-de-aplicacao/) mostra o que você domina ao fim de cada nível e guarda, no seu navegador, quais exemplos você já estudou.

1. **Fronteiras da aplicação**: quais operações a aplicação oferece e o que ela devolve para quem chama.
2. **Persistência sem vazar**: o modelo conversa com o banco sem conhecer colunas, sem carregar o mesmo registro duas vezes e sem perder a gravação de ninguém.
3. **Dependências para dentro**: a regra de negócio não depende de web, banco nem e-mail, e isso é verificado a cada build.
4. **Organizar a aplicação inteira**: camadas, fatias por funcionalidade ou módulos com fronteira verificada.

Antes deste caderno, ajudam o [Dependency Inversion (DIP)](https://flaviolovatti.github.io/principios-e-idiomas/nivel-1/05-dip.html), o [Adapter](https://flaviolovatti.github.io/padroes-gof/nivel-2/06-adapter.html) e o [Facade](https://flaviolovatti.github.io/padroes-gof/nivel-2/10-facade.html). Depois dele, vêm o DDD ([tático](https://flaviolovatti.github.io/modelagem-de-dominio/nivel-1/03-aggregate-boundary.html) e [estratégico](https://flaviolovatti.github.io/modelagem-de-dominio/nivel-3/08-bounded-contexts.html)) e a evolução de uma arquitetura que já existe ([Strangler Fig](https://flaviolovatti.github.io/evolucao-arquitetural/nivel-3/06-strangler-fig.html), [Fitness functions](https://flaviolovatti.github.io/evolucao-arquitetural/nivel-2/04-fitness-functions.html)).

## Como rodar

Requer JDK 25 ou mais recente. Não é preciso instalar o Maven: o wrapper (`./mvnw`) baixa a versão certa na primeira execução.

```bash
./mvnw -q compile exec:java                            # lista os exemplos
./mvnw -q compile exec:java -Dexec.args=3              # roda pelo número
./mvnw -q compile exec:java -Dexec.args=service-layer  # ou pelo id
```

Ou gere o jar uma vez e rode direto:

```bash
./mvnw -q package
java -jar target/arquitetura-de-aplicacao-1.0-SNAPSHOT.jar clean-architecture
```

Na IDE, abra a pasta como projeto Maven (pelo `pom.xml`) e rode o `main` de qualquer `XxxDemo`. A saída das demos é em UTF-8; se os acentos saírem quebrados no terminal, rode com `-Dstdout.encoding=UTF-8`.

## Conferindo as páginas

As páginas são HTML estático, e os trechos de código e as saídas que elas mostram são cópias. Um script confere que elas continuam em dia com o código e entre si (Launcher, navegação, índice, README, links, regiões de código e saídas das demos):

```bash
python3 scripts/check_docs.py              # conferências estáticas
python3 scripts/check_docs.py --run        # também compila e compara as saídas mostradas com as das demos
python3 scripts/check_docs.py --siblings   # também os links para os outros cadernos, clonados ao lado
scripts/run_all.sh                         # roda todas as demos e falha se alguma der erro
```

O GitHub Actions (`.github/workflows/check.yml`) roda, a cada push, o `run_all.sh` e o `check_docs.py --run`. O `--siblings` precisa dos outros cadernos clonados ao lado e fica para rodar localmente.

## Exemplos

| # | Exemplo | Nível | Cenário | Código | Página |
|---|---|---|---|---|---|
| 01 | Service Layer | 1 · Fronteiras | Cancelamento de pedido por app, job e atendimento | `servicelayer` | [página](docs/nivel-1/01-service-layer.html) |
| 02 | DTO | 1 · Fronteiras | Pedido devolvido para o app sem expor o modelo | `dto` | [página](docs/nivel-1/02-dto.html) |
| 03 | Data Mapper | 2 · Persistência | Catálogo de produtos e a migração de colunas | `datamapper` | [página](docs/nivel-2/03-data-mapper.html) |
| 04 | Identity Map | 2 · Persistência | Checkout que carrega a mesma cliente por três caminhos | `identitymap` | [página](docs/nivel-2/04-identity-map.html) |
| 05 | Unit of Work | 2 · Persistência | Gravações de uma operação numa transação só | `unitofwork` | [página](docs/nivel-2/05-unit-of-work.html) |
| 06 | Optimistic Offline Lock | 2 · Persistência | Duas pessoas editando o mesmo registro | `optimisticlock` | [página](docs/nivel-2/06-optimistic-offline-lock.html) |
| 07 | Ports & Adapters | 3 · Dependências | Checkout com a regra presa no controller | `ports` | [página](docs/nivel-3/07-ports-and-adapters.html) |
| 08 | Clean Architecture | 3 · Dependências | Reserva de salas de reunião | `clean` | [página](docs/nivel-3/08-clean-architecture.html) |
| 09 | Vertical Slice Architecture | 4 · Organização | API de reservas em camadas e em fatias | `slices` | [página](docs/nivel-4/09-vertical-slices.html) |
| 10 | Monolito modular | 4 · Organização | Um processo dividido em módulos com fronteira verificada | `modular` | [página](docs/nivel-4/10-modular-monolith.html) |

O código de cada exemplo fica em `src/main/java/aplicacao/<pacote>`.

## Na prática

O [arquitetura-de-aplicacao-exemplos](https://github.com/flaviolovatti/arquitetura-de-aplicacao-exemplos) ([páginas](https://flaviolovatti.github.io/arquitetura-de-aplicacao-exemplos/)) dá o passo seguinte: uma plataforma de pagamentos que conversa com três bancos simulados, em Go, Java 25 e Rust, com os padrões deste caderno trabalhando juntos sob falha real. Lá aparecem o Service Layer (01), o Data Mapper (03), o Unit of Work (05) e o Optimistic Offline Lock (06) na API de pagamentos e no ledger, o Ports & Adapters (07) no conector bancário, a Clean Architecture (08) na separação entre núcleo e framework, e o monolito modular (10) com o Spring Modulith.

## Origem

Os exemplos vieram de dois cadernos, na reorganização por tema: 01 a 07 do design-pattern-learning (antes 30, 31, 27, 28, 29, 49 e 26) e 08 a 10 do software-architecture-learning (antes 01, 21 e 04).
