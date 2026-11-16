# Dicionário de Palavras Polissêmicas: API

Backend do TCC (UTFPR): dicionário de palavras polissêmicas para a Comunidade Surda.
Java 21 + Spring Boot 3, rodando em AWS Lambda (SnapStart) atrás de um API Gateway HTTP API, com DynamoDB.

## Rotas

| Rota | Descrição |
|---|---|
| `GET /health` | Verificação de funcionamento |
| `GET /words?letter=b` | Palavras publicadas de uma letra (`limit`, `cursor`) |
| `GET /words/{wordId}` | Palavra com os sentidos aprovados |
| `GET /words/search?q=bamco` | Busca aproximada, até 10 resultados |

## Pré-requisitos

- JDK 21 (o `JAVA_HOME` precisa apontar para ele)
- Maven 3.9+
- Docker, para os testes de integração e para o DynamoDB Local
- AWS SAM CLI e AWS CLI, para o deploy

## Testes

```bash
mvn test
```

Os testes de integração sobem um DynamoDB Local em contêiner. **Sem o Docker rodando eles são pulados**, não falham; confira no resumo do Maven se `WordApiIntegrationTest` executou.

## Rodar local

Com o DynamoDB Local:

```bash
docker run -d -p 8000:8000 amazon/dynamodb-local
```

Criar a tabela e carregar as palavras iniciais (pode rodar mais de uma vez):

```bash
DYNAMODB_ENDPOINT=http://localhost:8000 mvn spring-boot:run -Dspring-boot.run.profiles=seed -Dspring-boot.run.arguments=--seed.create-table=true
```

Subir a API em `http://localhost:8080`:

```bash
DYNAMODB_ENDPOINT=http://localhost:8000 mvn spring-boot:run
```

No PowerShell, defina a variável antes do comando: `$env:DYNAMODB_ENDPOINT = "http://localhost:8000"`.

## Deploy (AWS SAM)

A partir da pasta `infra/`:

```bash
sam build
sam deploy                      # ambiente dev (stack tcc-dicionario-dev)
sam deploy --config-env prod    # ambiente prod, pede confirmação
```

O `sam build` executa os testes. A região e o perfil da CLI estão em `infra/samconfig.toml`.

### Seed na AWS

A tabela é criada pelo SAM; o seed só grava as palavras. Roda da sua máquina, com as suas credenciais (o Lambda não tem permissão de escrita):

```bash
AWS_PROFILE=tcc WORDS_TABLE=words-dev mvn spring-boot:run -Dspring-boot.run.profiles=seed
```

## Estrutura

```
src/main/java/br/edu/utfpr/dicionario/
  StreamLambdaHandler.java   entrada no Lambda
  Application.java           entrada na execução local
  config/                    configuração (clientes do DynamoDB)
  controller/                rotas HTTP; só recebe a requisição e chama o serviço
  service/                   regras de negócio (listagem, detalhe, busca, seed)
  repository/                acesso ao DynamoDB
  model/                     itens gravados no banco (Word, Sense)
  dto/                       formatos de resposta da API
  util/                      funções sem estado (normalização de termos)
  runner/                    execução pela linha de comando (seed)
seed/words.json              palavras iniciais (conteúdo provisório)
infra/template.yaml          infraestrutura (Lambda, HTTP API, tabela words)
```

O conteúdo de `seed/words.json` é provisório: os textos foram gerados para o desenvolvimento, as imagens são de marcação e o vídeo é um genérico do YouTube, não em Libras.
