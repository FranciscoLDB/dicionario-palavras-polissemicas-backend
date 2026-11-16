# Dicionário de Palavras Polissêmicas: API

Backend do TCC (UTFPR): dicionário de palavras polissêmicas para a Comunidade Surda.
Java 21 + Spring Boot 3, rodando em AWS Lambda (SnapStart) atrás de um API Gateway HTTP API, com DynamoDB.

## Rotas

Todas as rotas ficam sob `/api`.

| Rota | Acesso | Descrição |
|---|---|---|
| `GET /api/health` | público | Verificação de funcionamento |
| `GET /api/words?letter=b` | público | Palavras publicadas de uma letra (`limit`, `cursor`) |
| `GET /api/words/{wordId}` | público | Palavra com os sentidos aprovados |
| `GET /api/words/search?q=bamco` | público | Busca aproximada, até 10 resultados |
| `POST /api/auth/register` | público | Cria uma conta `USER` não verificada e envia o link de verificação (24 h) |
| `POST /api/auth/verify-email` | público | Confirma o e-mail com o token do link (uso único) |
| `POST /api/auth/resend-verification` | autenticado | Reenvia o link; no máximo 3 por hora |
| `POST /api/auth/login` | público | Login com e-mail e senha; devolve o access token (JWT, 15 min) e define o cookie de refresh (7 dias) |
| `POST /api/auth/refresh` | cookie | Troca o cookie de refresh por um novo par de tokens (uso único) |
| `POST /api/auth/logout` | cookie | Invalida o refresh token e apaga o cookie |
| `GET /api/auth/me` | autenticado | Dados do usuário do token |
| `GET /api/admin/users?role=USER` | ADMIN | Lista usuários de um perfil (listar `ADMIN` ou `MASTER` é só para o MASTER) |
| `PATCH /api/admin/users/{id}` | ADMIN | Bloqueia ou desbloqueia (`status`); mudar `role` é só para o MASTER |
| `POST /api/admin/admins` | MASTER | Cria um administrador |
| `DELETE /api/admin/admins/{id}` | MASTER | Remove um administrador |

Rotas autenticadas esperam o cabeçalho `Authorization: Bearer <accessToken>`.
Qualquer rota que não esteja listada como pública em `SecurityConfig` exige login.

Perfis: `MASTER` > `ADMIN` > `USER`. Um ADMIN só age sobre contas `USER`; o MASTER também sobre `ADMIN`. O MASTER é único, criado pelo seed, e não pode ser alterado, bloqueado nem removido pela API. Bloquear alguém ou mudar seu perfil derruba as sessões dessa pessoa.

O refresh token vai só no cookie `refreshToken` (`HttpOnly; Secure; SameSite=Strict; Path=/api/auth`), nunca no corpo. Reapresentar um refresh token já usado revoga todas as sessões do usuário. Cinco senhas erradas seguidas bloqueiam o login por 15 minutos (resposta 423).

## Pré-requisitos

- JDK 21 (o `JAVA_HOME` precisa apontar para ele)
- Maven 3.9+
- Docker, para os testes de integração e para o DynamoDB Local
- AWS SAM CLI e AWS CLI, para o deploy

## Testes

```bash
mvn test
```

Os testes de integração sobem um DynamoDB Local em contêiner. **Sem o Docker rodando eles são pulados**, não falham; confira no resumo do Maven se `WordApiIntegrationTest` e `AuthApiIntegrationTest` executaram.

## Rodar local

### 1. Configuração

Copie `.env.example` para `.env` e preencha. O `.env` não vai para o Git.

| Variável | Uso |
|---|---|
| `DYNAMODB_ENDPOINT` | `http://localhost:8000` para o DynamoDB Local; vazio usa a AWS |
| `JWT_SECRET` | Segredo que assina os tokens; mínimo de 32 caracteres. A aplicação não inicia sem ele |
| `MASTER_NAME`, `MASTER_EMAIL`, `MASTER_PASSWORD` | Só para o seed criar o usuário MASTER |
| `FRONTEND_URL` | Opcional, padrão `http://localhost:5173`. Base do link de verificação de e-mail |
| `COOKIE_SECURE` | Opcional, padrão `true`. Com `false` o cookie de refresh trafega por HTTP; usar só em teste local |

Os comandos abaixo carregam o `.env` no Git Bash com `set -a; . ./.env; set +a`. No PowerShell, defina cada variável com `$env:NOME = "valor"`.

### 2. DynamoDB Local

```bash
docker run -d --rm --name tcc-dynamodb-local -p 8000:8000 amazon/dynamodb-local
```

Os dados ficam em memória: somem quando o contêiner para.

### 3. Seed

Cria as tabelas, carrega as palavras iniciais e cria o MASTER. Pode rodar mais de uma vez sem duplicar nada.

```bash
set -a; . ./.env; set +a; mvn spring-boot:run -Dspring-boot.run.profiles=seed -Dspring-boot.run.arguments=--seed.create-tables=true
```

### 4. API

Sobe em `http://localhost:8080`:

```bash
set -a; . ./.env; set +a; mvn spring-boot:run
```

### E-mails em ambiente local

Nenhum e-mail é enviado. O link de verificação aparece no log da aplicação, em uma linha com `[E-MAIL LOCAL]`. O token é a parte depois de `token=`; envie-o em `POST /api/auth/verify-email` no corpo `{"token": "..."}`.

## Deploy (AWS SAM)

A partir da pasta `infra/`:

```bash
sam build
sam deploy                      # ambiente dev (stack tcc-dicionario-dev)
sam deploy --config-env prod    # ambiente prod, pede confirmação
```

O `sam build` executa os testes. A região e o perfil da CLI estão em `infra/samconfig.toml`.

> O template ainda não inclui a autenticação (tabelas `users` e `tokens`, permissões de escrita, segredo do JWT). Até isso entrar, um deploy sobe uma função que não inicia.

## Estrutura

```
src/main/java/br/edu/utfpr/dicionario/
  StreamLambdaHandler.java   entrada no Lambda
  Application.java           entrada na execução local
  config/                    configuração (DynamoDB, segurança, prefixo /api)
  controller/                rotas HTTP; só recebe a requisição e chama o serviço
  service/                   regras de negócio (palavras, busca, login, sessão, cadastro, administração, seed)
  repository/                acesso ao DynamoDB
  model/                     itens gravados no banco (Word, Sense, User, Token)
  dto/                       formatos de requisição e resposta da API
  security/                  filtro do JWT e respostas 401/403
  util/                      funções sem estado (normalização, política de senha)
  runner/                    execução pela linha de comando (seed)
seed/words.json              palavras iniciais (conteúdo provisório)
infra/template.yaml          infraestrutura (Lambda, HTTP API, tabela words)
```

O conteúdo de `seed/words.json` é provisório: os textos foram gerados para o desenvolvimento, as imagens são de marcação e o vídeo é um genérico do YouTube, não em Libras.
