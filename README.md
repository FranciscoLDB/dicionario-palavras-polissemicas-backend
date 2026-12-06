# Dicionário de Palavras Polissêmicas: API

Backend do TCC (UTFPR): dicionário de palavras polissêmicas para a Comunidade Surda.
Java 21 + Spring Boot 3, rodando em AWS Lambda (SnapStart) atrás de um API Gateway HTTP API, com DynamoDB.

## Rotas

Todas as rotas ficam sob `/api`.

| Rota | Acesso | Descrição |
|---|---|---|
| `GET /api/health` | público | Verificação de funcionamento |
| `GET /api/words` | público | Todas as palavras publicadas com seus sentidos aprovados, em ordem alfabética (`limit`, `cursor`) |
| `GET /api/words?letter=b` | público | O mesmo, só para uma letra |
| `GET /api/words/{wordId}` | público | Palavra com os sentidos aprovados |
| `GET /api/words/search?q=bamco` | público | Busca aproximada, até 10 resultados |
| `POST /api/contributions` | login + e-mail verificado | Sugere palavra ou sentido (fica `PENDING`); por enquanto só `mode: RECORDING_REQUEST` |
| `GET /api/contributions/mine` | login | Sugestões enviadas pela pessoa, com o status atual |
| `GET /api/admin/moderation/summary` | ADMIN | Quantidade de sentidos em cada status (as abas da moderação) |
| `GET /api/admin/moderation/senses?status=PENDING` | ADMIN | Sentidos de um status, um por linha (`q` busca pela palavra ou pelo nome do sentido; `limit`, `cursor`). `APPROVED` inclui os sentidos sem sugestão |
| `GET /api/admin/moderation` | ADMIN | Fila antiga, por palavra (`limit`, `cursor`); o front não usa mais |
| `GET /api/admin/words/{wordId}` | ADMIN | Palavra com todos os sentidos, dados da contribuição e `version` |
| `POST /api/admin/words/{wordId}/senses/{senseId}/start-recording` | ADMIN | Marca para gravação (`version`) |
| `POST /api/admin/words/{wordId}/senses/{senseId}/approve` | ADMIN | Aprova e publica (`version`, `youtubeVideo` obrigatório, textos opcionais) |
| `POST /api/admin/words/{wordId}/senses/{senseId}/reject` | ADMIN | Rejeita (`version`, `reviewNote` obrigatório) |
| `POST /api/admin/words` | ADMIN | Cria palavra com o primeiro sentido, já aprovado (vídeo obrigatório) |
| `PATCH /api/admin/words/{wordId}` | ADMIN | Corrige a grafia (mesmo `wordId`) |
| `DELETE /api/admin/words/{wordId}?version=` | MASTER | Remove a palavra, se não houver sugestão em aberto |
| `POST /api/admin/words/{wordId}/senses` | ADMIN | Acrescenta sentido aprovado |
| `PUT /api/admin/words/{wordId}/senses/{senseId}` | ADMIN | Substitui o conteúdo do sentido (sem mudar o status) |
| `DELETE /api/admin/words/{wordId}/senses/{senseId}?version=` | MASTER | Exclui o sentido em qualquer status, com vídeo e imagem (e a palavra, se era o último) |

A documentação completa para o front está em `docs/openapi.yaml` (abre em <https://editor.swagger.io>).
| `POST /api/auth/register` | público | Cria uma conta `USER` não verificada e envia o link de verificação (24 h) |
| `POST /api/auth/verify-email` | público | Confirma o e-mail com o token do link (uso único) |
| `POST /api/auth/resend-verification` | autenticado | Reenvia o link; no máximo 3 por hora |
| `POST /api/auth/login` | público | Login com e-mail e senha; devolve o access token (JWT, 15 min) e define o cookie de refresh (7 dias) |
| `POST /api/auth/refresh` | cookie | Troca o cookie de refresh por um novo par de tokens (uso único) |
| `POST /api/auth/logout` | cookie | Invalida o refresh token e apaga o cookie |
| `GET /api/auth/me` | autenticado | Dados do usuário do token |
| `GET /api/admin/users?role=USER` | MASTER | Lista usuários de um perfil |
| `PATCH /api/admin/users/{id}` | MASTER | Bloqueia ou desbloqueia (`status`) e muda o perfil entre `USER` e `ADMIN` (`role`) |
| `POST /api/admin/admins` | MASTER | Cria um administrador |
| `DELETE /api/admin/admins/{id}` | MASTER | Remove um administrador |

Rotas autenticadas esperam o cabeçalho `Authorization: Bearer <accessToken>`.
Qualquer rota que não esteja listada como pública em `SecurityConfig` exige login.

Perfis: `MASTER` > `ADMIN` > `USER`. A gestão de usuários é só do MASTER; o ADMIN modera e cadastra conteúdo, mas recebe `403` em `/api/admin/users/**` e `/api/admin/admins/**`. O MASTER é único, criado pelo seed, e não pode ser alterado, bloqueado nem removido pela API. Bloquear alguém ou mudar seu perfil derruba as sessões dessa pessoa.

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

Os testes de integração sobem um DynamoDB Local e uma MinIO (S3 local, para os vídeos enviados) em contêineres. **Precisam do Docker rodando**; sem ele, falham ao iniciar.

## Rodar local

### 1. Configuração

Copie `.env.example` para `.env` e preencha. O `.env` não vai para o Git.

| Variável | Uso |
|---|---|
| `DYNAMODB_ENDPOINT` | `http://localhost:8000` para o DynamoDB Local; vazio usa a AWS |
| `JWT_SECRET` | Segredo que assina os tokens; mínimo de 32 caracteres. A aplicação não inicia sem ele |
| `MASTER_NAME`, `MASTER_EMAIL`, `MASTER_PASSWORD` | Só para o seed criar o usuário MASTER |
| `FRONTEND_URL` | Opcional, padrão `http://localhost:5173`. Base do link de verificação de e-mail |
| `EMAIL_PROVIDER`, `EMAIL_FROM` | Opcionais. Padrão `log` (link no console). Na AWS o template define `ses` e o remetente |
| `JWT_SECRET_PARAMETER` | Só na AWS: nome do parâmetro do SSM com o segredo, usado quando `JWT_SECRET` está vazio |
| `COOKIE_SECURE` | Opcional, padrão `true`. Com `false` o cookie de refresh trafega por HTTP; usar só em teste local |
| `S3_ENDPOINT` | `http://localhost:9000` para a MinIO local (vídeos enviados); vazio usa o S3 da AWS |
| `UPLOADS_BUCKET` | Opcional, padrão `uploads-local`. Bucket dos vídeos; criado sozinho na MinIO |
| `S3_CORS_ORIGINS` | Opcional, padrão `http://localhost:3000`. Endereço do front que envia vídeos e imagens |
| `IMAGES_BUCKET` | Opcional, padrão `images-local`. Bucket das imagens publicadas; criado sozinho na MinIO, com leitura pública |
| `IMAGES_BASE_URL` | `http://localhost:9000/images-local` no local. Base do `imageUrl` das imagens enviadas; na AWS é o endereço do site |

Os comandos abaixo carregam o `.env` no Git Bash com `set -a; . ./.env; set +a`. No PowerShell, defina cada variável com `$env:NOME = "valor"`.

### 2. DynamoDB Local

```bash
docker run -d --rm --name tcc-dynamodb-local -p 8000:8000 amazon/dynamodb-local
```

Os dados ficam em memória: somem quando o contêiner para.

Para o envio de vídeo, suba também a MinIO (S3 local). A imagem oficial `minio/minio` saiu do Docker Hub; a da Bitnami é a mesma MinIO:

```bash
docker run -d --rm --name tcc-minio -p 9000:9000 -e MINIO_ROOT_USER=minioadmin -e MINIO_ROOT_PASSWORD=minioadmin bitnamilegacy/minio
```

E defina `S3_ENDPOINT=http://localhost:9000` e `IMAGES_BASE_URL=http://localhost:9000/images-local` no `.env`. Os buckets (envios e imagens) são criados quando a API inicia.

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

> Teste sempre localmente antes. O deploy cria recursos na conta AWS.

O template (`infra/template.yaml`) cria: a função Lambda, a HTTP API, as tabelas `words`, `users` e `tokens`, o bucket do front e uma distribuição CloudFront que serve o front e encaminha `/api/*` para a API. Região e perfil da CLI ficam em `infra/samconfig.toml`.

Os comandos abaixo são para o ambiente `dev`, no PowerShell. Para `prod`, troque `dev` por `prod` e acrescente `--config-env prod` no `sam deploy`.

### Uma vez por ambiente, antes do primeiro deploy

**1. Segredo do JWT no SSM Parameter Store.** O valor é gerado na hora e não aparece na tela:

```powershell
$b = New-Object byte[] 48; [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); aws ssm put-parameter --name /tcc-dicionario/dev/jwt-secret --type SecureString --value ([Convert]::ToBase64String($b)) --profile tcc --region us-east-2
```

Sem esse parâmetro o deploy falha: a função lê o segredo ao iniciar, e com SnapStart a inicialização acontece durante o deploy.

**2. Remetente no SES.** Verifique o endereço que vai enviar os e-mails e clique no link que a AWS manda para ele:

```powershell
aws sesv2 create-email-identity --email-identity SEU_EMAIL --profile tcc --region us-east-2
```

Enquanto a conta estiver no *sandbox* do SES, só endereços verificados **recebem** e-mail. Para cadastrar outras pessoas, verifique também o endereço delas ou peça acesso de produção ao SES.

### Deploy

A partir da pasta `infra/`:

```powershell
sam build
```

```powershell
sam deploy
```

O `sam build` executa os testes. A criação da distribuição CloudFront leva alguns minutos. Os parâmetros (`Stage`, `EmailFrom`, `FrontendUrl`) ficam em `parameter_overrides` no `infra/samconfig.toml`.

**Em um ambiente novo são dois deploys.** O endereço do site só existe depois do primeiro: faça o primeiro sem `FrontendUrl`, pegue a saída `SiteUrl`, acrescente `FrontendUrl=https://XXXX.cloudfront.net` ao `parameter_overrides` do ambiente e rode `sam deploy` de novo. Até isso ser feito, os links de verificação apontam para um endereço inválido de propósito.

### Depois do deploy

- **Verificar:** abra a saída `HealthUrl` (`https://XXXX.cloudfront.net/api/health`).
- **Seed:** as tabelas são criadas pelo SAM; o seed grava as palavras iniciais e o MASTER. Roda da sua máquina, com as suas credenciais. Defina `AWS_REGION=us-east-2`, `WORDS_TABLE=words-dev`, `USERS_TABLE=users-dev`, `TOKENS_TABLE=tokens-dev`, `JWT_SECRET_PARAMETER=/tcc-dicionario/dev/jwt-secret`, `MASTER_EMAIL` e `MASTER_PASSWORD`, **sem** `DYNAMODB_ENDPOINT` nem `JWT_SECRET`, e rode `mvn spring-boot:run "-Dspring-boot.run.profiles=seed"`.
  - O SDK Java não lê as credenciais do `aws login` pelo `AWS_PROFILE`. Antes do seed, exporte credenciais temporárias para a sessão do PowerShell: `aws configure export-credentials --profile tcc --format powershell | Invoke-Expression`.
  - No Git Bash, defina também `MSYS_NO_PATHCONV=1`; sem isso o nome do parâmetro (que começa com `/`) é convertido em caminho do Windows.
- **Front:** os arquivos vão para o bucket da saída `FrontendBucketName`.
- **Remover tudo:** `sam delete` (esvazie o bucket do front antes). O parâmetro do SSM e a identidade do SES são removidos à parte.

### O que já foi exercitado na AWS

No ambiente `dev` (16/11/2026) foram confirmados pelo CloudFront: consulta e busca de palavras, login, cookie de sessão, refresh, logout, portal de administração, a leitura do segredo no SSM com SnapStart e o seed. **Ainda não confirmado:** o cadastro com envio real pelo SES (depende da verificação do remetente).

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
seed/palavras-base.json      base de 25 palavras do protótipo (carregar com --seed.file=seed/palavras-base.json)
infra/template.yaml          infraestrutura (Lambda, HTTP API, tabelas, bucket do front, CloudFront)
```

O conteúdo de `seed/words.json` é provisório: os textos foram gerados para o desenvolvimento, as imagens são de marcação e o vídeo é um genérico do YouTube, não em Libras.
