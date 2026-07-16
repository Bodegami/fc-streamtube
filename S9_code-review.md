# SI-02.9 — Code Review

**Escopo:** Recuperação de senha — `POST /api/auth/forgot-password` + `POST /api/auth/reset-password`.

**Arquivos revisados:**
- `backend/src/main/java/com/fcstreamtube/application/usecases/RequestPasswordResetUseCase.java` (novo)
- `backend/src/main/java/com/fcstreamtube/application/usecases/ResetPasswordUseCase.java` (novo)
- `backend/src/main/java/com/fcstreamtube/interfaces/controllers/AuthController.java` (modificado)
- `backend/src/main/resources/application.yml` (modificado)
- `backend/src/test/java/com/fcstreamtube/application/usecases/RequestPasswordResetUseCaseTest.java` (novo)
- `backend/src/test/java/com/fcstreamtube/application/usecases/ResetPasswordUseCaseTest.java` (novo)
- `backend/src/test/java/com/fcstreamtube/auth/AuthPasswordRecoveryE2ETest.java` (novo)

**Suíte executada:** `./gradlew test` — 101/101 passando (build limpo, sem `--rerun` forçado necessário além da confirmação inicial).

---

## Round 1

### 🔴 Bloqueante

Nenhum item bloqueante. O fluxo atende às regras de negócio e aos critérios de aceitação do plano (`phase-02-user-auth.md` → SI-02.9): resposta `202` neutra independente da existência do e-mail, emissão de token `PASSWORD_RESET` só quando o e-mail existe, `204` na redefinição válida, `410 INVALID_TOKEN` para token inexistente/usado/expirado, e o e2e prova que o login com a nova senha funciona e que a senha antiga permanece inalterada em caso de token inválido.

### 🟡 Importante

**CR-01 — Duplicação de lógica de emissão de token entre `RequestPasswordResetUseCase` e `ResendConfirmationUseCase`.**
Os dois use cases são estruturalmente idênticos: `deleteByUserIdAndType` → gerar `UUID.randomUUID()` → `Instant.now().plus(24, ChronoUnit.HOURS)` → montar `UserToken` → `save` → montar URL → disparar e-mail. A única diferença real é o `UserTokenType`, a base da URL (`baseUrl` vs `frontendUrl`) e qual método do `EmailGateway` é chamado. Isso já era apontado como "candidata a extração" nas observations de SI-02.7 (`docs/phases/phase-02-user-auth/progress.md:102`) e permanece não resolvido em SI-02.9 — agora com uma terceira instância (`RegisterUserUseCase` também repete o mesmo bloco de emissão, linhas 57-64). DRY: extrair um colaborador (`PasswordTokenIssuer`/`UserTokenFactory` em `application/` ou método utilitário no domínio) que receba `UserTokenType`, TTL e uma função de URL, elimina a triplicação e reduz o risco de as três cópias divergirem (TTL, por exemplo) conforme o código evolui.

**CR-02 — Duplicação simétrica na validação/consumo de token entre `ResetPasswordUseCase` e `ConfirmAccountUseCase`.**
Mesma observação do lado da leitura: `findByToken` → `filter(type)` → `orElseThrow("not found")` → `isUsed()` → `isExpired(now)` → buscar `User` → `save` reconstruído → `save` do token com `usedAt = now()`. É o mesmo esqueleto em ambas as classes, só trocando o efeito colateral sobre o `User` (marcar `emailConfirmed=true` vs. trocar `passwordHash`) e as mensagens de exceção. Vale extrair um método de validação compartilhado (ex: `UserToken requireValid(String tokenValue, UserTokenType type)` em um serviço de domínio/aplicação), mantendo as mensagens de erro distintas via parâmetro.

**CR-03 — `UserToken.isValidFor(...)` continua sem nenhum caller de produção.**
O método foi introduzido em SI-02.7 especificamente prevendo o uso em SI-02.9 (ver progress.md SI-02.7: "`isValidFor` fica disponível para o fluxo `PASSWORD_RESET` de SI-02.9"), mas `ResetPasswordUseCase` optou pela variante granular (`isUsed()`/`isExpired()` inline) pelo mesmo motivo documentado em SI-02.7 (preservar mensagens de erro distintas). O método segue como código morto — nunca invocado fora do teste de domínio `UserTokenTest`. Duas saídas válidas: (a) remover `isValidFor` do domínio (YAGNI — nada o usa e a decisão de não usá-lo já foi tomada duas vezes), ou (b) resolver CR-02 criando um validador compartilhado que de fato o utilize. Deixá-lo parado como "vai ser usado depois" pela terceira vez não é mais uma decisão neutra.

**CR-04 — Modelo anêmico: `User`/`UserToken` são reconstruídos por fora em vez de se automodificarem.**
`ResetPasswordUseCase` (linha 48) e `ConfirmAccountUseCase` (linha 41) chamam `new User(user.id(), user.name(), user.email(), newPasswordHash, ...)` para mudar um único campo; o mesmo ocorre com `new UserToken(token.id(), ..., Instant.now())` para marcar o token como usado — repetido literalmente em `ConfirmAccountUseCase` e agora em `ResetPasswordUseCase`. O guia de DDD do projeto veta modelos anêmicos e pede que entidades defendam suas invariantes via métodos de comportamento (`docs/guides/domain-driven-design.md` → "Veto a Modelos Anêmicos"). `UserToken` já ganhou `isUsed()`/`isExpired()`/`isValidFor()` como comportamento — um `markUsed()` que retorna uma cópia com `usedAt = Instant.now()` é o próximo passo natural e elimina a duplicação apontada em CR-02 ao mesmo tempo. Da mesma forma, um `User.withPasswordHash(String)`/`withEmailConfirmed()` evita reconstrução manual campo a campo (frágil a mudanças de schema — adicionar um campo novo ao record exige tocar todos os call sites de reconstrução).

**CR-05 — TTL de 24h hardcoded e repetido em três use cases.**
`Instant.now().plus(24, ChronoUnit.HOURS)` aparece idêntico em `RegisterUserUseCase`, `ResendConfirmationUseCase` e agora `RequestPasswordResetUseCase`. Já sinalizado como débito em progress.md ("sem config dedicada de TTL"), mas cada nova cópia aumenta o custo de uma futura mudança (ex: diferenciar TTL de confirmação vs. reset — ver CR-06 abaixo). Extrair para uma constante ou `@Value("${app.token.ttl-hours:24}")` resolve isso independentemente da extração de CR-01.

### 🟢 Sugestão / Observação

**CR-06 — TTL de 24h para reset de senha é longo para o risco do fluxo.**
O plano não especifica TTL para `PASSWORD_RESET` (nem para `EMAIL_CONFIRMATION`), então o uso do mesmo valor não viola o contrato — mas vale registrar como nota de segurança: tokens de reset de senha costumam ter uma janela de validade bem mais curta que tokens de confirmação de conta (OWASP recomenda tipicamente 15–60 min para reset, dado que a posse do link equivale a takeover imediato da conta), justamente porque o risco de interceptação/vazamento do e-mail é o mesmo mas o blast radius é maior. Não é bloqueante para este SI — é uma decisão de produto/segurança que vale uma TD explícita se for revisitada, possivelmente junto com CR-05.

**CR-07 — Reset de senha não invalida tokens JWT já emitidos.**
Após um reset de senha bem-sucedido, qualquer `access_token` (JWT) emitido antes da troca continua válido até a expiração natural (`Max-Age=3600`, 1h) — a sessão antiga não é revogada. Dado que a arquitetura de TD-01 é deliberadamente stateless (sem tabela de sessão/blacklist), isso é uma limitação arquitetural conhecida e aceita desde a decisão técnica da fase, não uma falha de implementação deste SI. Registrado apenas para visibilidade — não bloqueante.

**CR-08 — Disparo do e-mail antes do commit da transação (débito já aceito, presente novamente aqui).**
`RequestPasswordResetUseCase.issuePasswordResetToken` chama `emailGateway.sendPasswordResetEmail` dentro do método `@Transactional`, antes do commit — mesmo padrão e mesmo risco residual já aceitos em SI-02.6 (CR-07) e SI-02.7 (CR-03): se o commit falhar após o `save` do token, o e-mail aponta para um token nunca persistido. Nenhuma ação nova necessária aqui — mencionado apenas para manter o rastro de que a resolução combinada (`@TransactionalEventListener(phase = AFTER_COMMIT)`), quando feita, deve cobrir os três use cases (`RegisterUserUseCase`, `ResendConfirmationUseCase`, `RequestPasswordResetUseCase`).

**CR-09 — Nomenclatura do use case diverge do endpoint.**
`RequestPasswordResetUseCase` cobre o endpoint `forgotPassword`; `ResetPasswordUseCase` cobre `resetPassword`. A segunda combinação é 1:1 (nome do use case = nome do método do controller); a primeira não. Cosmético — não vale retrabalho isolado, mas ao tocar esses arquivos por outro motivo, considerar alinhar o nome (`ForgotPasswordUseCase`) para consistência com o restante do controller (`RegisterUserUseCase`↔`register`, `LoginUseCase`↔`login`, etc. também não são 100% 1:1, então este é um padrão pré-existente, não uma regressão).

**Positivo — o que está bem feito:**
- Regra de neutralidade anti-enumeração (`202` sempre, sem revelar existência do e-mail) implementada corretamente e coberta por teste E2E dedicado.
- Atomicidade via `@Transactional` em ambos os use cases, seguindo o padrão já estabelecido desde CR-01 de SI-02.6.
- Verificação de tipo de token (`t.type() == UserTokenType.PASSWORD_RESET`) antes de aceitar o token — um token `EMAIL_CONFIRMATION` válido não pode ser usado para resetar senha, e o teste `givenTokenOfDifferentType_...` cobre esse caso explicitamente.
- Validação de campos (`@NotBlank @Email @Size(max = 255)` no e-mail, `@NotBlank @Size(min = 8, max = 128)` na nova senha) espelha exatamente `### API Contracts → Validation Rules` do plano.
- Nenhuma dependência de `domain`/`application` aponta para `infrastructure`/`interfaces` — regra de dependência da Clean Architecture respeitada.
- Nenhuma anotação de infraestrutura vazou para `domain/entities` (`User`, `UserToken` seguem POJOs/records puros).
- Cobertura de teste consistente com FIRST (unitários com Mockito, sem I/O; E2E com Testcontainers real, sem H2) e nomenclatura `given_when_then` seguida à risca.
- E2E prova a integração ponta a ponta real: reset seguido de login com a nova senha, e confirmação de que a senha antiga permanece intacta após tentativa de reset com token inválido — vai além de checar apenas o HTTP status.

---

## Próximos passos

Os itens 🟡 (CR-01 a CR-05) são o foco recomendado para a próxima rodada: eles convergem em uma única ação de refatoração — extrair emissão e validação de token para colaboradores compartilhados — que resolve simultaneamente a duplicação (DRY), o código morto (`isValidFor`) e o modelo anêmico (CR-04), sem exigir mudança de contrato de API nem novos testes de comportamento (os testes atuais continuam válidos, cobrindo o colaborador extraído por trás dos use cases existentes).

---

## Round 2

**Suíte executada:** `./gradlew test --rerun` — `BUILD SUCCESSFUL`, 107/107 testes passando (contagem somada diretamente dos relatórios JUnit XML em `build/test-results`, não apenas do log do Gradle). O salto de 101 → 107 bate com o que está documentado em `docs/phases/phase-02-user-auth/progress.md` (novos: `UserTokenIssuerTest`, `UserTokenValidatorTest`, `UserTest`, mais um teste de `markUsed()` em `UserTokenTest`).

### 🔴 Bloqueante

Nenhum.

### CR-01 a CR-05 — Verificados e resolvidos

Refatoração cross-cutting aplicada como recomendado no "Próximos passos" do Round 1: novo pacote `application/tokens/` com dois colaboradores compartilhados, consumidos por todos os use cases que antes duplicavam a lógica.

- **CR-01/CR-02 (duplicação de emissão/validação) — resolvido.** `UserTokenIssuer.issue(userId, type)` (`application/tokens/UserTokenIssuer.java`) concentra `deleteByUserIdAndType` → gerar UUID → calcular `expiresAt` → `save`; consumido agora por `RegisterUserUseCase`, `ResendConfirmationUseCase` e `RequestPasswordResetUseCase` — a tripla duplicação virou uma única implementação. `UserTokenValidator.requireValid(tokenValue, type, tokenLabel)` (`application/tokens/UserTokenValidator.java`) concentra a busca + validação de tipo/uso/expiração, consumido por `ConfirmAccountUseCase` e `ResetPasswordUseCase`, preservando as mensagens de erro distintas via parâmetro `tokenLabel` ("Confirmation" / "Password reset"). Confirmado lendo os cinco use cases: nenhum deles monta mais um `UserToken` de emissão ou repete o bloco de validação manualmente.
- **CR-03 (`isValidFor` sem caller) — resolvido.** `UserTokenValidator.requireValid` agora usa `token.isValidFor(type, now)` como gate primário (`UserTokenValidator.java:26`), com fallback granular (`isUsed()` → "already used", senão "expired") só para escolher a mensagem certa. O método deixou de ser código morto sem regressão na granularidade das mensagens — confirmado por `UserTokenValidatorTest`, que cobre os quatro casos (não encontrado, tipo errado, expirado, já usado) com asserção de mensagem exata.
- **CR-04 (modelo anêmico) — resolvido.** `UserToken.markUsed()` e `User.withPasswordHash(...)`/`User.withEmailConfirmed()` foram adicionados como métodos de comportamento nos records (`domain/entities/UserToken.java:27`, `domain/entities/User.java:15-21`), cobertos por `UserTokenTest`/`UserTest` novos. `ResetPasswordUseCase`/`ConfirmAccountUseCase` chamam `user.withPasswordHash(...)`/`user.withEmailConfirmed()` e `token.markUsed()` em vez de reconstruir os records campo a campo — exatamente o ponto levantado no Round 1.
- **CR-05 (TTL hardcoded) — resolvido.** `app.token.ttl-hours` (`APP_TOKEN_TTL_HOURS`, default `24`) adicionado em `application.yml` e injetado via `@Value` só em `UserTokenIssuer` (`UserTokenIssuer.java:21`) — as três cópias de `Instant.now().plus(24, ChronoUnit.HOURS)` viraram uma. `UserTokenIssuerTest` cobre explicitamente que um TTL customizado é respeitado (`givenCustomTtl_whenIssue_thenExpiresAtRespectsConfiguredTtl`).

Os testes de unidade dos cinco use cases afetados (`RegisterUserUseCaseTest`, `ResendConfirmationUseCaseTest`, `ConfirmAccountUseCaseTest`, `ResetPasswordUseCaseTest`, `RequestPasswordResetUseCaseTest`) foram corretamente reescritos para mockar os novos colaboradores em vez do `UserTokenRepository` bruto — a cobertura granular de causa (expirado/usado/tipo errado) migrou de forma limpa para `UserTokenValidatorTest`, e os use cases mantiveram só caminho feliz + propagação de exceção + o caso "usuário não encontrado para token válido" (que é lógica própria do use case, não do validador). Essa é exatamente a fronteira de responsabilidade que o guia de testes do projeto pede (unit test testa o comportamento da própria unidade; não retesta o colaborador).

### 🟡 Importante

Nenhum item novo.

### 🟢 Sugestão / Observação

**CR-10 (novo) — checagem de tipo redundante em `UserTokenValidator.requireValid`.**
`requireValid` já filtra por tipo antes de chegar em `isValidFor`: `userTokenRepository.findByToken(tokenValue).filter(t -> t.type() == type).orElseThrow(...)` garante que, ao chegar em `token.isValidFor(type, now)` (linha 26), `token.type() == type` já é necessariamente verdadeiro — então a comparação de tipo feita de novo dentro de `isValidFor` nunca pode dar falso naquele ponto. Não é um bug (o resultado final está correto) nem custa nada em performance; é só uma redundância de leitura — quem lê `isValidFor` sem saber do filtro anterior pode achar que ele está fazendo trabalho útil de tipo ali. Não vale uma ação isolada; se `UserTokenValidator` for tocado de novo por outro motivo, considerar simplificar para `token.isUsed()` / `token.isExpired(now)` diretamente (já que o tipo foi resolvido pelo filtro), ou documentar com um comentário de uma linha por que a redundância é intencional (defesa em profundidade caso `isValidFor` seja chamado de outro lugar no futuro).

**CR-06 a CR-09 — confirmados como deliberadamente não tratados.**
Conferido em `docs/phases/phase-02-user-auth/progress.md` (SI-02.9, bullet final do Round 2): o time registrou explicitamente que TTL de 24h para reset (CR-06), não-invalidação de JWT após reset (CR-07), disparo de e-mail pré-commit (CR-08) e nome do use case (CR-09) permanecem em aberto por serem 🟢 sugestão, não bloqueantes. Concordo com a leitura — nenhum dos quatro é regra de negócio violada nem débito introduzido por este SI especificamente (CR-07 e CR-08 são decisões arquiteturais herdadas de SIs anteriores). Mantenho como registro histórico, sem reabrir como pendência.

**Positivo — adicional ao Round 1:**
- A extração não alterou nenhum contrato de API nem comportamento observável — toda a superfície pública (`AuthController`, `application.yml` fora do novo `app.token.ttl-hours`) ficou idêntica ao Round 1, confirmando que foi uma refatoração pura (comportamento preservado, testes como rede de segurança).
- `backend/CLAUDE.md` foi atualizado com o novo pacote `application/tokens/` no diagrama — a documentação de arquitetura do subprojeto não ficou desatualizada em relação ao código, prática que vinha sendo seguida desde SI-02.4/02.7.
- O reaproveitamento tocou arquivos de SIs já fechados (`RegisterUserUseCase`, `ResendConfirmationUseCase`, `ConfirmAccountUseCase` e seus testes) e isso foi registrado explicitamente em progress.md como consequência do review deste SI — mesmo precedente de rastreabilidade já usado em SI-02.8, evitando que a mudança pareça "invisível" nas observations dos SIs originais.

### Veredito

SI-02.9 aprovado. Todos os itens 🟡 do Round 1 foram resolvidos com testes novos cobrindo o comportamento extraído, sem regressão (107/107 verde) e sem mudança de contrato. O único apontamento novo (CR-10) é cosmético e não bloqueia o fechamento do SI.
