# phase-02-user-auth — Progress

**Status:** in_progress
**SIs:** 9/17 completed

### SI-02.1 — Migrations Flyway (users, user_tokens)
- **Status:** completed
- **Tests:** 4 passing
- **Observations:**
  - TDD não foi seguido neste SI (teste escrito após as migrations). Corrigido a partir do SI-02.2: teste escrito antes da implementação (ciclo RED → GREEN → REFACTOR).
  - OrbStack não estava rodando; iniciado programaticamente via `open -a OrbStack`. Symlink `/var/run/docker.sock` requer `sudo` e foi criado manualmente pelo usuário (sessão única).

### SI-02.2 — Entidades de domínio + mapeamento JPA + repositórios
- **Status:** completed
- **Tests:** 13 passing (após 2 rounds de code review)
- **Observations:**
  - Round 1: `deleteByUserIdAndType` usa `UserTokenType` no domínio; `createdAt` com `insertable = false`; `User` record inclui `createdAt`; `UserTokenMapper` protege `valueOf()` com `IllegalStateException`.
  - Round 2: e-mails hardcoded substituídos por `UUID.randomUUID()` suffix em todos os ITs; setters dead code (`setEmailConfirmed`, `setUsedAt`) removidos; `UserRepositoryAdapter.save()` usava `saveAndFlush()` + `entityManager.refresh()` (corrigido no Round 3).
  - Round 3: substituído `insertable = false` por `@CreationTimestamp` em `UserJpaEntity` — Hibernate popula o campo em memória antes do INSERT, eliminando a necessidade de `EntityManager` manual no adapter. `UserRepositoryAdapter` simplificado: removidos `EntityManager`, `@Transactional` e `saveAndFlush()` — padrão agora igual ao `UserTokenRepositoryAdapter`.
  - Campo `token` renomeado para `tokenValue` em `UserToken` record — eliminado accessor ambíguo `userToken.token()`.
  - FK `fk_user_tokens_user` sem `ON DELETE CASCADE` — aceitável no escopo atual. Criar migration corretiva quando surgir use case de deleção de usuário.
  - Round 4: `@CreationTimestamp` aplicado em `UserTokenJpaEntity.createdAt` — consistência com `UserJpaEntity` (ambos usam o mesmo padrão Hibernate).
  - Round 4: Teste `givenValidToken_whenPersisted_thenUuidIsGeneratedAutomatically` adicionado em `UserTokenRepositoryIT` — paridade de cobertura com `UserRepositoryIT`.
  - Round 4: `FlywayMigrationTests.givenBlankDatabase_whenApplicationStarts_thenNoDomainTablesExist` corrigido — asserção e nome atualizados para refletir V2+V3 (2 tabelas de domínio existem após todas as migrations).

### SI-02.3 — Spring Security: JWT em httpOnly cookie + STATELESS + PasswordEncoder
- **Status:** completed
- **Tests:** 7 passing (3 unit + 4 integration)
- **Observations:**
  - `SecurityConfig` em `infrastructure/security/`: constructor injection para `jwtSecret`, `JwtDecoder` (HMAC-SHA256 via `NimbusJwtDecoder.withSecretKey`), `SecurityFilterChain` (STATELESS, `oauth2ResourceServer`, endpoints públicos liberados). `PasswordEncoder` extraído para `PasswordEncoderConfig` (SRP).
  - `CookieBearerTokenResolver` como classe nomeada (`implements BearerTokenResolver`) — extrai JWT do cookie `access_token`, ignora valor vazio/blank, testável unitariamente.
  - `PasswordEncoderConfig` em `infrastructure/security/`: responsabilidade única de registrar o bean `DelegatingPasswordEncoder` com BCrypt default.
  - `AuthCookieHelper`: TTL injetado via `@Value("${app.jwt.expiration-seconds}")` no construtor — cookie e JWT compartilham a mesma fonte de verdade do YAML.
  - JWT secret lido de `${APP_JWT_SECRET}` com fallback de dev em `application.yml` — chave em bytes via `String.getBytes(UTF_8)`, sem base64.
  - `SecurityConstants.ACCESS_TOKEN_COOKIE` centraliza o nome do cookie `"access_token"` — `CookieBearerTokenResolver` e `AuthCookieHelper` referenciam a constante, eliminando duplicação de literal.
  - `SecurityConfigIT` usa `@Import(MeStubController.class)` para criar endpoint `/api/me` apenas no contexto de teste — sem poluir produção. Cobre: sem cookie (401), JWT válido (200), JWT expirado (401), assinatura inválida (401).
  - CSRF desabilitado — com `SameSite=Strict` e sessão STATELESS, a proteção é feita no browser.
  - **Decisão técnica:** `SecurityConfigIT` usa `@SpringBootTest` (contexto completo + Testcontainers) em vez de `@WebMvcTest`. Tradeoff consciente: overhead de CI (~5s) aceito em favor de simplicidade de configuração e fidelidade do contexto — evita a necessidade de mockar beans de infraestrutura (JPA, Flyway, `JwtDecoder`). Reavaliar quando o tempo total de CI se tornar relevante.

### SI-02.4 — Contrato de erro RFC 7807 ProblemDetail
- **Status:** completed
- **Tests:** 8 passing (após code review Round 1–5 — CR-01 a CR-25 aplicados; SI-02.4 pronto para commit)
- **Observations:**
  - `spring.mvc.problem-details.enabled: true` adicionado em `application.yml`; `spring-boot-starter-validation` adicionado em `build.gradle.kts` (necessário para `@Valid` / `@NotBlank` no Spring Boot 3).
  - Exceções de domínio em `domain/exceptions/`: `EmailAlreadyExistsException` (409), `InvalidCredentialsException` (401), `InvalidTokenException` (410) — cada uma com par de construtores `(String)` + `(String, Throwable)`.
  - `GlobalExceptionHandler` movido para `interfaces/advice/` (CR-11); estende `ResponseEntityExceptionHandler`; handlers `public` (CR-02); usa parâmetro `status` em vez de hardcode (CR-06); constante `INVALID_FIELDS_PROPERTY` (CR-07); headers criados via `new HttpHeaders() + addAll()` em vez do `writableHttpHeaders()` deprecated (CR-05).
  - Fallback `@ExceptionHandler(Exception.class)` adicionado (CR-03); loga `log.error("Unhandled exception: {}", ex.getMessage(), ex)` via SLF4J antes de retornar 500 (CR-13) — sem o log, stack traces de exceções não mapeadas seriam descartados silenciosamente em produção.
  - Testes assertam `$.title`, `$.detail`, `$.type`, `$.status` e valor da mensagem de validação (CR-04/08/09/15/16). `$.detail` do 400 assertado com valor exato `"Request body validation failed"` (CR-16) — string literal fixa no handler, não vinda de `ex.getMessage()`.
  - Teste `givenUnhandledException_whenThrown_thenReturns500WithProblemDetail` adicionado (CR-14) — cobre o caminho do handler genérico que foi introduzido sem ciclo RED→GREEN no Round 1.
  - Teste `GlobalExceptionHandlerIT` usa `@SpringBootTest` + `@WithMockUser` (classe) — endpoints do stub `/test/**` não estão no permit-all do `SecurityConfig`, então `@WithMockUser` injeta autenticação no contexto sem precisar de JWT real.
  - `backend/CLAUDE.md` atualizado: `domain/exceptions/` e `interfaces/advice/` adicionados ao diagrama de pacotes (CR-10).
  - CR-12 (`InvalidTokenException` genérico): diferido para revisão em SI-02.7 e SI-02.9, quando o contexto de tokens estiver implementado.
  - `log.error` do handler genérico usa `request.getDescription(false)` (produz `"uri=/caminho"`) — contexto HTTP preservado no log sem expor dados de sessão (CR-17). Padrão de log verificado em `givenUnhandledException` via `ListAppender` Logback.
  - Handler `@ExceptionHandler(AccessDeniedException.class)` adicionado antes do `Exception.class` genérico (CR-18) — evita que `@PreAuthorize` retorne 500 em vez de 403 quando method security for introduzida nos SIs futuros. Coberto por `givenAccessDeniedException_whenThrown_thenReturns403WithProblemDetail`.
  - Imports de `GlobalExceptionHandler` reorganizados: `org.springframework.security.*` movido para após `org.slf4j.*` (CR-21).
  - `handleAccessDenied` recebe `WebRequest request` e emite `log.warn("Access denied on [{}]", request.getDescription(false))` — trilha de auditoria para acessos negados no layer MVC; não loga `ex.getMessage()` para não vazar modelo de autorização (CR-22). Verificado por `givenAccessDeniedException_whenThrown_thenLogsWarnWithRequestUri` via `ListAppender`.
  - Teste `givenUnhandledException_whenThrown_thenReturns500WithProblemDetail` separado em dois (CR-19/CR-20): HTTP response + log behavior independentes. `hasSize(1)` substituído por `anySatisfy()` no teste de log — resiliente a adições futuras de log statements na classe.
  - Setup/teardown de `ListAppender` extraído para `@BeforeEach`/`@AfterEach` (CR-24) — eliminada duplicação de 5 linhas entre os dois métodos de log. Testes de log ficaram com apenas 3 linhas de corpo.
  - `import java.util.List` removido (CR-23) — ficou órfão após migração para `anySatisfy()`.
  - Imports de `GlobalExceptionHandler` totalmente ordenados (CR-25): `org.springframework.http.*` precede `org.springframework.security.*` dentro do grupo `springframework`.

### SI-02.5 — Serviço de e-mails transacionais (Spring Mail)
- **Status:** completed
- **Tests:** 12 passing (após code review — CR-01 a CR-07 aplicados)
- **Observations:**
  - `EmailGateway` criado em `application/ports/out/` — Output Port da Clean Architecture; Use Cases dependerão da interface, não da implementação concreta. `EmailService` agora `implements EmailGateway`. `backend/CLAUDE.md` atualizado com o novo pacote.
  - `EmailService` em `infrastructure/email/`: constructor injection para `JavaMailSender` e `from` (`@Value("${app.mail.from:...}")`); ambos os métodos `@Async`; falha SMTP capturada e logada via `log.error` — best-effort por design.
  - `log.info("Email sent to {}", to)` adicionado no caminho feliz — **temporário para diagnóstico inicial; remover quando a aplicação escalar** (log de alto volume é custoso em produção).
  - `@EnableAsync` em `FcStreamtubeBackendApplication` (main class) — idiomático para Spring Boot sem configuração adicional de executor.
  - Configuração SMTP em `application.yml` via env vars com defaults dev (`localhost:1025` = Mailhog): `${SMTP_HOST}`, `${SMTP_PORT}`, `${SMTP_USERNAME}`, `${SMTP_PASSWORD}`, `${SMTP_AUTH:false}`, `${SMTP_STARTTLS:false}`, `${APP_MAIL_FROM}`.
  - Testes cobrem: recipient, `from`, `subject`, body (URL presente), best-effort (exceção não propagada) e log behavior (`ListAppender`) — para ambos os métodos. Padrão `ListAppender` consistente com `GlobalExceptionHandlerIT` (SI-02.4).

### SI-02.6 — Cadastro de usuário: POST /api/auth/register
- **Status:** completed
- **Tests:** 9 passing (4 unit + 5 E2E) — após code review Round 2
- **Observations:**
  - `RegisterUserUseCase` em `application/usecases/`: valida e-mail único, hashea senha via `PasswordEncoder`, persiste `User` com `emailConfirmed=false`, gera token `EMAIL_CONFIRMATION` (UUID opaco, TTL 24h), dispara `EmailGateway.sendConfirmationEmail` com URL construída a partir de `app.base-url`.
  - `AuthController` criado em `interfaces/controllers/` com inner records `RegisterRequest`/`RegisterResponse`; validações Bean Validation inline no record.
  - `app.base-url: ${APP_BASE_URL:http://localhost:8080}` adicionado em `application.yml` — usado para construir a `confirmationUrl` passada ao `EmailGateway`.
  - Testes E2E (`AuthRegisterE2ETest`) usam `UUID.randomUUID()` como prefixo de e-mail para evitar colisão entre cenários no mesmo `beforeEach` truncate.
  - `@MockitoBean` (Spring Boot 3.4+ API) usado para mockar `EmailGateway` nos testes de integração — substitui o `@MockBean` deprecated.
  - **CR-01 (code review):** `@Transactional` adicionado em `execute` — `userRepository.save` e `userTokenRepository.save` são agora atômicos; falha no segundo save faz rollback do primeiro.
  - **CR-01 (code review):** `try/catch DataIntegrityViolationException` em torno do `userRepository.save` — race condition de cadastro concorrente traduz `500` → `409 EMAIL_ALREADY_EXISTS`. Teste unitário `givenConcurrentRegistration_...` cobre esse caminho.
  - **CR-03 (code review):** `RegisterControllerIT.java` removido — era subconjunto redundante de `AuthRegisterE2ETest`; cobertura equivalente mantida no E2E.
  - **CR-04 (code review):** Métodos de `AuthRegisterE2ETest` renomeados para o padrão `given_when_then` do projeto.
  - **CR-05 (code review):** `.gitkeep` removidos de `application/usecases/` e `interfaces/controllers/` — pacotes agora contêm classes reais.
  - **CR-06 (code review):** `UserRepositoryAdapter.save()` alterado para `saveAndFlush` — força o INSERT de forma síncrona dentro do `@Transactional`, garantindo que (a) o `try/catch DataIntegrityViolationException` captura a violação de constraint na corrida concorrente e (b) o e-mail de confirmação só é disparado após a persistência do usuário ser confirmada pelo banco. Teste de concorrência real (`givenConcurrentRegistration_whenSameEmail_thenExactlyOneSucceedsAndOneConflicts`) adicionado em `AuthRegisterE2ETest` com `CyclicBarrier` + `ExecutorService` para validar o comportamento com duas threads simultâneas.

### SI-02.7 — Confirmação de conta: GET /api/auth/confirm + POST /api/auth/resend-confirmation
- **Status:** completed
- **Tests:** 21 passing (14 unit + 7 E2E) — após code review Round 1–2 (CR-01/CR-02 aplicados; suíte completa 80/80; SI aprovado no Round 2)
- **Observations:**
  - TDD seguido: RED run com 13 testes falhando por comportamento (skeletons vazios) → implementação → GREEN com 13 passando. Mesmo ciclo repetido no Round 1 do code review (5 testes novos em RED → fixes → GREEN).
  - **Round 1 / CR-01:** `GET /api/auth/confirm` com `token` ausente/vazio retornava `ProblemDetail` default do Spring (`title: "Bad Request"`, sem `invalidFields`) — fora do contrato `VALIDATION_ERROR` de SI-02.4. `GlobalExceptionHandler` ganhou overrides de `handleHandlerMethodValidationException` (token vazio) e `handleMissingServletRequestParameter` (token ausente), com montagem do ProblemDetail extraída para o método privado `validationProblem(...)` compartilhado com `handleMethodArgumentNotValid` (DRY entre os três handlers). `detail` dos novos caminhos: `"Request parameter validation failed"`. Cobertos por 2 testes novos em `AuthConfirmE2ETest`.
  - **Round 1 / CR-02:** regra de validade de token movida para o domínio — `UserToken` deixou de ser record anêmico e ganhou `isUsed()`, `isExpired(now)` e `isValidFor(expectedType, now)`, cobertos por `UserTokenTest` (6 testes). Aplicada a variante granular (em vez do `isValidFor` único como filtro) para preservar as mensagens distintas de erro no `detail` ("not found" / "already used" / "expired"). `ConfirmAccountUseCase` usa `isUsed()`/`isExpired()`; `isValidFor` fica disponível para o fluxo `PASSWORD_RESET` de SI-02.9 (sem caller de produção até lá — coberto por teste de domínio; CR-04 do Round 2 registra o mesmo ponto: conectar a um caller real em SI-02.9 ou removê-lo se o fluxo de reset optar por outra abordagem).
  - **Round 1 / CR-03 — DÉBITO TÉCNICO (aceito, não bloqueante):** `ResendConfirmationUseCase` dispara `sendConfirmationEmail` (`@Async`) antes do commit da transação — se o commit falhar após o `save` do token, o usuário recebe link para token nunca persistido. Mesmo risco residual aceito como CR-07 em SI-02.6 (`RegisterUserUseCase`). Adicionalmente, não há constraint de "no máximo um token `EMAIL_CONFIRMATION` ativo por usuário" (duas chamadas concorrentes de resend podem gerar dois tokens válidos — probabilidade baixa, sem impacto de segurança). Resolver os dois use cases juntos quando adotar `@TransactionalEventListener(phase = AFTER_COMMIT)` para disparo de e-mail pós-commit.
  - `UserRepository.findById(UUID)` adicionado ao port de domínio + `UserRepositoryAdapter` — necessário para carregar o usuário a partir do `userId` do token; não estava previsto explicitamente no plano.
  - Tabela de Tests do plano listava `ConfirmControllerIT.java`; cobertura consolidada no `AuthConfirmE2ETest` (target_file do spec `auth-confirm.plan.md`) — mesmo racional do CR-03 de SI-02.6, que removeu `RegisterControllerIT` como subconjunto redundante do E2E.
  - `ResendConfirmationUseCaseTest` criado além da tabela do plano — os caminhos neutros (e-mail inexistente e usuário já confirmado → no-op) não são cobertos pelo spec E2E e o TDD exige teste para cada comportamento implementado.
  - Decisão: resend para usuário já confirmado é no-op neutro (202, sem e-mail, sem token) — o plano não especifica; evita reemissão de token para conta já confirmada.
  - Spec esperava "ProblemDetail com code INVALID_TOKEN"; o contrato estabelecido em SI-02.4 não emite propriedade `errorCode` — asserção feita via status 410 + title "Invalid Token". Emissão de `errorCode` do Error Catalog segue como gap potencial (relacionado ao CR-12 diferido).
  - Duplicação de emissão de token (UUID opaco + TTL 24h + construção de URL) entre `RegisterUserUseCase` e `ResendConfirmationUseCase` — candidata a extração quando SI-02.9 adicionar o fluxo de reset.
  - Symlink `/var/run/docker.sock` ausente no início da sessão (macOS limpa `/var/run` no boot); recriado automaticamente ao iniciar o OrbStack via `open -a OrbStack` — sem necessidade de `sudo` manual desta vez.

### SI-02.8 — Login e sessão: POST /api/auth/login + POST /api/auth/logout + GET /api/me
- **Status:** completed
- **Tests:** 11 passing (5 unit + 6 E2E) — após code review (CR-01 a CR-09 aplicados; suíte completa do backend 90/90; SI aprovado no Round 3)
- **Observations:**
  - `TokenIssuer` criado em `application/ports/out/` (Output Port, mesmo padrão de `EmailGateway`) + `JwtTokenIssuer` em `infrastructure/security/` — usa `JwtEncoder` (`NimbusJwtEncoder` com `ImmutableSecret` sobre o mesmo `app.jwt.secret` HMAC já usado pelo `JwtDecoder`; derivação da `SecretKey` extraída para `jwtSigningKey()` privado, compartilhado entre `jwtDecoder()` e `jwtEncoder()` — CR-03). Claims: `sub` = userId, `email`, `iat`/`exp` (TTL de `app.jwt.expiration-seconds`).
  - `GetCurrentUserUseCase` criado além da tabela do plano (não previsto explicitamente) — mantém a convenção "um UseCase por ação" para `/api/me`; carrega o usuário pelo `sub` do JWT via `UserRepository.findById`, lançando `UnauthenticatedException("Authentication required")` para o caso de sessão órfã (JWT válido, usuário deletado) — mensagem genérica, sem vazar o UUID interno na resposta pública (CR-07). `GetCurrentUserUseCaseTest` adicionado (mesmo racional do `ResendConfirmationUseCaseTest` em SI-02.7 — teste além da tabela).
  - `AuthController` perdeu o `@RequestMapping("/api/auth")` de classe — `GET /api/me` não está sob `/api/auth` (path top-level per API Contracts), então os demais endpoints (`register`, `confirm`, `resend-confirmation`, `login`, `logout`) passaram a declarar o path completo em cada `@XxxMapping`, mantendo todos os endpoints de auth (incl. `me`) no mesmo `AuthController`, conforme nomeado literalmente pela Technical action 3 do SI ("Criar `AuthController#me`"). `RegisterResponse`/`LoginResponse`/`MeResponse` (shape idêntico `{id, email, name}`) consolidados em um único `UserResponse` reaproveitado pelos três endpoints (CR-05).
  - Tabela de Tests do plano listava `SessionControllerIT.java`; consolidado em `AuthSessionE2ETest` (`target_file` do spec `auth-login.plan.md`) — mesmo racional de CR-03 (SI-02.6) e da consolidação em SI-02.7.
  - **CR-01 (code review, bloqueante):** `AuthController#me` (`GET /api/me`, real) colidia com o `MeStubController` já existente em `SecurityConfigIT` (stub criado em SI-02.3, antes do endpoint real existir) — mapeamento ambíguo derrubava o `ApplicationContext` e quebrava a suíte completa (`./gradlew test` com 4 falhas). Removido o stub de `SecurityConfigIT`; os dois cenários que ele simulava (sem cookie → 401, JWT válido → 200) já são cobertos com dados reais por `AuthSessionE2ETest`; `SecurityConfigIT` manteve apenas os dois cenários que `AuthSessionE2ETest` não cobre — JWT expirado e JWT com assinatura inválida — validando o `SecurityFilterChain` isoladamente contra o endpoint real.
  - **CR-02/CR-08 (code review):** `401` de `GET /api/me` e `POST /api/auth/logout` sem cookie não carregava `ProblemDetail` — a `AuthenticationException` é interceptada pelo `ExceptionTranslationFilter` do Spring Security antes do `DispatcherServlet`, nunca chegando ao `GlobalExceptionHandler`. Resolvido com `ProblemDetailAuthenticationEntryPoint` (`infrastructure/security/`, `@Component implements AuthenticationEntryPoint` — classe própria, seguindo o padrão já estabelecido por `CookieBearerTokenResolver`, em vez de bean-lambda dentro de `SecurityConfig`), que serializa um `ProblemDetail` (`title: "Unauthenticated"`, `Content-Type: application/problem+json`) via `ObjectMapper` diretamente na resposta; `SecurityConfig` apenas injeta o bean em `securityFilterChain(...)`. Débito do CR-12 (`code`/`errorCode` ausente no `ProblemDetail`, diferido desde SI-02.4/07) permanece — o `title` "Unauthenticated" identifica a categoria de erro, mas o corpo ainda não carrega um `code` machine-readable.
  - **CR-04/CR-09 (code review):** `GetCurrentUserUseCase` lançava `InvalidCredentialsException` para o caso de sessão órfã — semanticamente incorreto (`INVALID_CREDENTIALS` é reservado para e-mail/senha errados no login). Criada `UnauthenticatedException` (`domain/exceptions/`) para esse caso. O `title` `"Unauthenticated"` do `ProblemDetail` é literal duplicado (não uma constante compartilhada) entre `GlobalExceptionHandler#handleUnauthenticated` (caminho do domínio) e `ProblemDetailAuthenticationEntryPoint` (caminho do filter chain) — decisão deliberada (CR-09): uma tentativa inicial (CR-06) centralizou o literal como `UnauthenticatedException.TITLE`, mas isso vazava vocabulário de apresentação HTTP (RFC 7807 `title`) para dentro do domínio e acoplava `ProblemDetailAuthenticationEntryPoint` a uma exceção que ele nunca lança/captura (ele reage a `AuthenticationException` do Spring Security, não a exceções de domínio). Revertido — duplicação de uma palavra entre dois arquivos é mais barata que esse acoplamento. Cobertura adicionada em `GlobalExceptionHandlerIT` (stub `/test/unauthenticated`), mirando o padrão já existente de um stub por exceção nesse arquivo.
  - `LoginRequest.password` não tem `@Size` (login apenas confere `matches`, não reforça política de senha — isso é responsabilidade de `register`/`reset-password`).
  - Code review tocou também arquivos de teste de SIs anteriores como consequência dos fixes acima: `SecurityConfigIT.java` (SI-02.3, CR-01) e `GlobalExceptionHandlerIT.java` (SI-02.4, CR-04) — registrado aqui porque a mudança nasceu do code review deste SI, não retroage às observations desses SIs.

### SI-02.9 — Recuperação de senha: POST /api/auth/forgot-password + POST /api/auth/reset-password
- **Status:** completed
- **Tests:** Round 1: 11 passing (2 unit `RequestPasswordResetUseCaseTest` + 5 unit `ResetPasswordUseCaseTest` + 4 E2E `AuthPasswordRecoveryE2ETest`). Round 2 (pós-refatoração): suíte completa do backend 107/107 — `ResetPasswordUseCaseTest` reduzido para 3 (validação granular de causa migrou para `UserTokenValidatorTest`), `RequestPasswordResetUseCaseTest` e `AuthPasswordRecoveryE2ETest` inalterados.
- **Observations:**
  - Toda a infraestrutura de domínio/porta necessária já existia de SIs anteriores: `UserTokenType.PASSWORD_RESET`, `EmailGateway#sendPasswordResetEmail` (porta + `EmailService` já implementados desde SI-02.5), `UserTokenRepository#deleteByUserIdAndType/findByToken/save`, `UserRepository#findByEmail/findById/save`, `InvalidTokenException` (410, genérica, já reusada de SI-02.7). Nenhuma mudança de porta/repositório foi necessária.
  - `RequestPasswordResetUseCase` espelha `ResendConfirmationUseCase` (SI-02.7): busca neutra por e-mail (`findByEmail(...).ifPresent(...)`, sem exceção quando o e-mail não existe — controller sempre retorna 202), invalida tokens `PASSWORD_RESET` antigos via `deleteByUserIdAndType`, emite novo token UUID opaco com TTL 24h (mesmo padrão hardcoded de `RegisterUserUseCase`/`ResendConfirmationUseCase` — sem config dedicada de TTL).
  - **Nova config `app.frontend-url`** (`APP_FRONTEND_URL`, default dev `http://localhost:4200`) adicionada em `application.yml` — necessária porque, ao contrário do link de confirmação (que aponta para o próprio endpoint backend `GET /api/auth/confirm`), o `### Events/Messages → email.password_reset` do Tech Spec exige que o link do e-mail aponte para a tela do frontend `/reset-password?token=...` (fluxo de formulário, não um GET redirecionável). Não prevista explicitamente nas Technical actions do SI, mas necessária para satisfazer o contrato do evento.
  - `ResetPasswordUseCase` espelha `ConfirmAccountUseCase` (SI-02.7): valida tipo/uso/expiração do token, reconstrói `User` com novo `passwordHash`. **Superado no Round 2** — ver bullets abaixo.
  - `RequestPasswordResetUseCaseTest` criado além da tabela de Tests do plano (mesmo racional de `ResendConfirmationUseCaseTest` em SI-02.7 e `GetCurrentUserUseCaseTest` em SI-02.8) — cobre o caminho neutro (e-mail inexistente → no-op) não coberto em detalhe pelo spec E2E.
  - Tabela de Tests do plano listava `PasswordRecoveryControllerIT.java`; consolidado em `AuthPasswordRecoveryE2ETest` (`target_file` do spec `auth-forgot-password.plan.md`) — mesmo racional de CR-03 (SI-02.6) e das consolidações em SI-02.7/SI-02.8.
  - `AuthController` perdeu novamente a possibilidade de `@RequestMapping` de classe (já não tinha, desde SI-02.8) — `forgotPassword`/`resetPassword` seguem o padrão de path completo por método, mesma constructor injection de use cases.
  - CR-12 (débito técnico de `errorCode`/`code` ausente no `ProblemDetail`, diferido desde SI-02.4) permanece: o spec de teste menciona `code INVALID_TOKEN`, mas a asserção real segue o contrato já estabelecido (`status` 410 + `title` "Invalid Token"), mesma decisão de SI-02.7.
  - **Round 2 (code review `S9_code-review.md`, CR-01 a CR-05 aplicados):** refatoração cross-SI que resolve a tríplice duplicação de emissão/validação de token identificada entre SI-02.6/07/09. Escopo tocou arquivos de SIs já fechados como consequência direta do review deste SI (mesmo precedente de SI-02.8, que tocou `SecurityConfigIT`/`GlobalExceptionHandler`) — registrado aqui, não retroage às observations de SI-02.6/07.
    - Novo pacote `application/tokens/`: `UserTokenIssuer` (invalida tokens antigos do tipo + emite novo UUID opaco com TTL configurável) e `UserTokenValidator` (`requireValid(tokenValue, type, tokenLabel)`, mensagens de causa distintas via parâmetro `tokenLabel`). Consumidos por `RegisterUserUseCase`, `ResendConfirmationUseCase`, `RequestPasswordResetUseCase` (emissão) e `ConfirmAccountUseCase`, `ResetPasswordUseCase` (validação) — elimina a triplicação/duplicação apontada em CR-01/CR-02.
    - **CR-03 resolvido:** `UserTokenValidator.requireValid` finalmente usa `UserToken.isValidFor(type, now)` como gate primário (estava sem caller de produção desde SI-02.7); as mensagens de causa distinta (not found / already used / expired) são derivadas com um fallback granular só quando `isValidFor` retorna `false`, preservando o `detail` client-facing do `ProblemDetail` (que usa `ex.getMessage()` — confirmado em `GlobalExceptionHandler`).
    - **CR-04 resolvido:** `UserToken.markUsed()` e `User.withPasswordHash(String)`/`withEmailConfirmed()` adicionados como métodos de comportamento (guia de DDD do projeto veta modelo anêmico) — eliminam a reconstrução manual campo-a-campo repetida em `ConfirmAccountUseCase`/`ResetPasswordUseCase`.
    - **CR-05 resolvido:** TTL extraído para `app.token.ttl-hours` (`APP_TOKEN_TTL_HOURS`, default `24`) em `application.yml`, injetado via `@Value` em `UserTokenIssuer` — elimina os 3 hardcodes de `Instant.now().plus(24, ChronoUnit.HOURS)`.
    - `RegisterUserUseCase`/`ResendConfirmationUseCase`/`RequestPasswordResetUseCase` passaram a depender de `UserTokenIssuer` em vez de `UserTokenRepository` diretamente; `ConfirmAccountUseCase`/`ResetPasswordUseCase` passaram a depender também de `UserTokenValidator`, mas mantiveram `UserTokenRepository` para o `save(token.markUsed())` final.
    - Testes de unidade dos 5 use cases reescritos para mockar os novos colaboradores em vez do `UserTokenRepository` diretamente; a cobertura granular de causa (expirado/usado/tipo errado) migrou para `UserTokenValidatorTest` (novo) — `ConfirmAccountUseCaseTest` e `ResetPasswordUseCaseTest` mantiveram só o caminho feliz + propagação de exceção. Novos: `UserTokenIssuerTest`, `UserTokenValidatorTest`, `UserTest` (não existia; `User` não tinha métodos antes), `UserTokenTest` ganhou teste de `markUsed()`.
    - CR-06 (TTL de 24h longo para reset de senha, nota de segurança OWASP), CR-07 (JWT não invalidado após reset), CR-08 (e-mail antes do commit) e CR-09 (nome do use case) foram deliberadamente **não** aplicados neste round — são 🟢 sugestão/observação, não pedem mudança de código agora; ver `S9_code-review.md` para o racional completo.

### SI-02.10 — Bootstrap do projeto Angular + Angular Material
- **Status:** pending
- **Tests:** pending
- **Observations:** none

### SI-02.11 — Infra de auth no cliente: ProblemDetail, ErrorHandlerService, AuthService e guard
- **Status:** pending
- **Tests:** pending
- **Observations:** none

### SI-02.12 — Componentes compartilhados de layout de auth
- **Status:** pending
- **Tests:** pending
- **Observations:** none

### SI-02.13 — Componente password-strength
- **Status:** pending
- **Tests:** pending
- **Observations:** none

### SI-02.14b — Tela /signup (Create user account)
- **Status:** pending
- **Tests:** pending
- **Observations:** none

### SI-02.15b — Tela /login (User login)
- **Status:** pending
- **Tests:** pending
- **Observations:** none

### SI-02.16b — Tela /forgot-password (Reset password)
- **Status:** pending
- **Tests:** pending
- **Observations:** none

### SI-02.17b — Tela /reset-password (Set new password)
- **Status:** pending
- **Tests:** pending
- **Observations:** none
