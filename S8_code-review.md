# Code Review — SI-02.8: Login e sessão (POST /api/auth/login + POST /api/auth/logout + GET /api/me)

## Escopo

Arquivos não commitados em `feature/user-auth-02` referentes ao SI-02.8:

| Arquivo | Tipo |
|---|---|
| `backend/src/main/java/com/fcstreamtube/application/ports/out/TokenIssuer.java` | novo |
| `backend/src/main/java/com/fcstreamtube/application/usecases/LoginUseCase.java` | novo |
| `backend/src/main/java/com/fcstreamtube/application/usecases/GetCurrentUserUseCase.java` | novo |
| `backend/src/main/java/com/fcstreamtube/infrastructure/security/JwtTokenIssuer.java` | novo |
| `backend/src/test/java/com/fcstreamtube/application/usecases/LoginUseCaseTest.java` | novo |
| `backend/src/test/java/com/fcstreamtube/application/usecases/GetCurrentUserUseCaseTest.java` | novo |
| `backend/src/test/java/com/fcstreamtube/auth/AuthSessionE2ETest.java` | novo |
| `backend/src/main/java/com/fcstreamtube/infrastructure/security/SecurityConfig.java` | modificado (`jwtEncoder`) |
| `backend/src/main/java/com/fcstreamtube/interfaces/controllers/AuthController.java` | modificado (`login`, `logout`, `me`) |
| `docs/phases/phase-02-user-auth/progress.md` | modificado |

**Validação empírica** (não apenas leitura estática — subi o contexto real com Testcontainers/OrbStack):

```
./gradlew test --tests LoginUseCaseTest --tests GetCurrentUserUseCaseTest --tests AuthSessionE2ETest --tests SecurityConfigIT
→ 14 tests completed, 4 failed (todos em SecurityConfigIT)

./gradlew test (suíte completa do backend)
→ 90 tests completed, 4 failed — BUILD FAILED
```

O SI em si (`LoginUseCaseTest` + `GetCurrentUserUseCaseTest` + `AuthSessionE2ETest` → 10 testes) passa integralmente, batendo com o que `progress.md` registra. Mas a suíte completa **não** passa — ver CR-01. Isso contradiz o deliverable da fase "Backend testes passam (`./gradlew test`)".

---

## Round 1

### CR-01 — `GET /api/me` real colide com o `MeStubController` de `SecurityConfigIT`, quebrando a suíte inteira ⛔ BLOQUEANTE

**Arquivos:** `AuthController.java:98-102` (novo mapeamento `GET /api/me`), `SecurityConfigIT.java:36,100-106` (stub pré-existente de SI-02.3)

```java
// AuthController.java (novo, SI-02.8)
@GetMapping("/api/me")
public MeResponse me(@AuthenticationPrincipal Jwt jwt) { ... }
```

```java
// SecurityConfigIT.java (já existia desde SI-02.3)
@Import(SecurityConfigIT.MeStubController.class)
class SecurityConfigIT {
    ...
    @RestController
    static class MeStubController {
        @GetMapping("/api/me")
        ResponseEntity<String> me() { return ResponseEntity.ok("authenticated"); }
    }
}
```

`SecurityConfigIT` foi escrito em SI-02.3 com um controller-stub próprio para `/api/me`, já que o endpoint real ainda não existia. Agora que `AuthController#me` mapeia o mesmo path `/api/me`, o Spring Boot escaneia **os dois** controllers no mesmo `ApplicationContext` de teste (`@SpringBootTest(classes = FcStreamtubeBackendApplication.class)` faz component scan completo do pacote base + `@Import` adiciona o stub por cima) — mapeamento ambíguo. O contexto falha ao subir (`BeanCreationException` em cascata a partir de `WebSecurityConfiguration`), e os 4 testes de `SecurityConfigIT` quebram com `IllegalStateException: Failed to load ApplicationContext`, não com uma falha de asserção.

**Validação empírica:**

```
90 tests completed, 4 failed
→ com.fcstreamtube.infrastructure.security.SecurityConfigIT: tests="4" failures="4"
  Caused by: BeanCreationException: Error creating bean with name
  'org.springframework.security.config.annotation.web.configuration.WebSecurityConfiguration'
```

Isso quebra a suíte completa do backend (`./gradlew test` falha), violando diretamente o deliverable "Backend testes passam" da fase e o próprio `backend/CLAUDE.md` (testes de integração via Testcontainers, mas que precisam efetivamente subir o contexto).

**Solução:** `AuthSessionE2ETest` (deste SI) já cobre com o endpoint **real** os quatro cenários que o stub de `SecurityConfigIT` simulava (`givenNoCookie_whenMe_thenReturns401`, `givenValidCookie_whenMe_thenReturns200WithUser`) mais os específicos de assinatura/expiração do JWT que só `SecurityConfigIT` cobre (`givenExpiredJwtInCookie...`, `givenJwtWithWrongSignatureInCookie...`). Duas opções, ambas legítimas:

1. **Remover o `MeStubController` de `SecurityConfigIT`** e portar os dois cenários que `AuthSessionE2ETest` ainda não cobre (JWT expirado, JWT com assinatura errada) para lá — closes o gap sem manter um stub redundante que hoje colide com produção.
2. Manter `SecurityConfigIT` como suíte de baixo nível do `SecurityFilterChain` (sem depender de um endpoint de negócio), trocando o path do stub para algo neutro (ex.: `/api/_internal-security-probe`) — mais artificial, prefira a opção 1.

Prefira a opção 1: elimina duplicação de intenção (dois testes "verificando se `/api/me` exige JWT válido") e mata o stub morto.

---

### CR-02 — `401` de `/api/me` e `/api/auth/logout` sem cookie não tem corpo `ProblemDetail` — mesma classe do débito já aceito em SI-02.4/07, mas agora afeta endpoints reais 💡 SUGESTÃO (não bloqueante, conforme decisão já registrada)

**Arquivos:** `SecurityConfig.java` (nenhum `AuthenticationEntryPoint` customizado), `GlobalExceptionHandler.java` (não intercepta `AuthenticationException` — nem precisaria, o filtro nunca chega ao `DispatcherServlet` nesse caminho)

Quando a requisição chega sem cookie `access_token` (ou com JWT expirado/inválido), o `ExceptionTranslationFilter` do Spring Security intercepta a `AuthenticationException` **antes** do `DispatcherServlet`/`@RestControllerAdvice` e delega ao `AuthenticationEntryPoint` default do `oauth2ResourceServer()` — que responde `401` sem corpo `ProblemDetail` e sem `Content-Type: application/problem+json`. Isso quebra a garantia estabelecida em SI-02.4 ("Toda resposta de erro tem `Content-Type: application/problem+json`") especificamente para o `errorCode UNAUTHENTICATED` do `### Error Catalog`, que este SI é o primeiro a exercitar de fato em produção (`GET /api/me`, `POST /api/auth/logout`).

`progress.md` já documenta isso corretamente como "mesma classe do gap do `code` ausente" (CR-12 diferido em SI-02.4/07) e não como algo novo — concordo que não é uma regressão introduzida aqui, é a mesma decisão de débito técnico se repetindo. Mantenho como não bloqueante por consistência com as rodadas anteriores, mas registro que a partir deste SI o gap deixa de ser teórico: `/api/me` e `/api/auth/logout` são endpoints de produção reais (não mais só um teste de infraestrutura como em SI-02.3), e o `AuthService` do frontend (SI-02.11, próximo) vai consumir exatamente esse `401` no boot da aplicação. Pelo doc, o frontend só precisa do *status* (não do corpo) para `/api/me` ("Resposta `401` de `/api/me` resulta em estado 'não autenticado' sem erro de runtime") — então não é bloqueante para SI-02.11 — mas vale decidir explicitamente, antes da Fase 03, se esse débito será pago (`AuthenticationEntryPoint` customizado emitindo `ProblemDetail`) ou formalmente aceito como exceção permanente ao contrato RFC 7807.

**Sugestão de solução (quando decidirem pagar o débito):**

```java
@Bean
public AuthenticationEntryPoint problemDetailAuthenticationEntryPoint() {
    return (request, response, authException) -> {
        response.setStatus(HttpStatus.UNAUTHORIZED.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        ProblemDetail body = ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, "Authentication required");
        body.setTitle("Unauthenticated");
        objectMapper.writeValue(response.getWriter(), body);
    };
}
```

registrado via `.oauth2ResourceServer(oauth2 -> oauth2.authenticationEntryPoint(...).jwt(...))`.

---

### CR-03 — Derivação da `SecretKey` HMAC duplicada entre `jwtDecoder()` e `jwtEncoder()` 💡 SUGESTÃO

**Arquivo:** `SecurityConfig.java:37-51`

```java
@Bean
public JwtDecoder jwtDecoder() {
    byte[] keyBytes = jwtSecret.getBytes(StandardCharsets.UTF_8);
    SecretKey key = new SecretKeySpec(keyBytes, "HmacSHA256");
    return NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
}

@Bean
public JwtEncoder jwtEncoder() {
    byte[] keyBytes = jwtSecret.getBytes(StandardCharsets.UTF_8);
    SecretKey key = new SecretKeySpec(keyBytes, "HmacSHA256");
    JWKSource<SecurityContext> jwkSource = new ImmutableSecret<>(key);
    return new NimbusJwtEncoder(jwkSource);
}
```

As quatro linhas de derivação da chave (`getBytes` + `new SecretKeySpec(..., "HmacSHA256")`) são idênticas nos dois beans — violação simples de DRY, e um risco real: se algum dia o algoritmo mudar em um bean e não no outro, o encoder e o decoder passam a usar chaves/algoritmos incompatíveis silenciosamente (só estoura em runtime, na primeira tentativa de decodificar um token recém-emitido). Extrair um bean/método privado:

```java
private SecretKey jwtSigningKey() {
    return new SecretKeySpec(jwtSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
}
```

e reutilizar em ambos os beans.

---

### CR-04 — `GetCurrentUserUseCase` reaproveita `InvalidCredentialsException` para um cenário semanticamente diferente 💡 SUGESTÃO

**Arquivo:** `GetCurrentUserUseCase.java:19-22`

```java
public User execute(UUID userId) {
    return userRepository.findById(userId)
            .orElseThrow(() -> new InvalidCredentialsException("User not found for id: " + userId));
}
```

Esse `orElseThrow` só é alcançado quando o JWT já foi validado (assinatura + expiração) pelo `SecurityFilterChain` — ou seja, a requisição *tem* uma sessão válida, mas o usuário referenciado no `sub` não existe mais (conta deletada após o token ser emitido). Isso não é "credenciais inválidas" no sentido do `### Error Catalog` (que reserva `INVALID_CREDENTIALS` para e-mail/senha incorretos no login); é mais próximo de uma sessão órfã/`UNAUTHENTICATED`. Hoje o `title` retornado ("Invalid Credentials") vai confundir quem estiver depurando esse caso raro. Não é bloqueante (cenário de baixa probabilidade, sem impacto de segurança — ainda retorna `401`), mas se o time decidir fechar o CR-02 criando um `AuthenticationEntryPoint`/exceção dedicada para `UNAUTHENTICATED`, vale reaproveitar a mesma exceção aqui em vez de `InvalidCredentialsException`.

---

### CR-05 — `RegisterResponse`, `LoginResponse` e `MeResponse` são records idênticos duplicados três vezes 💡 SUGESTÃO

**Arquivo:** `AuthController.java:55,68,70`

```java
record RegisterResponse(UUID id, String email, String name) {}
...
record LoginResponse(UUID id, String email, String name) {}
record MeResponse(UUID id, String email, String name) {}
```

Os três contratos (`### API Contracts` de `register`, `login` e `/api/me`) são, de fato, o mesmo shape `{id, email, name}` — não é coincidência, é a mesma representação pública de `User` reaproveitada em três respostas. Consolidar em um único `record UserResponse(UUID id, String email, String name) {}` usado nos três endpoints elimina a duplicação sem perder nada (KISS/DRY) — hoje, se o contrato de resposta mudar (ex.: adicionar `emailConfirmed`), é preciso lembrar de editar três records em vez de um.

---

## Pontos positivos observados

- **Abstração de porta correta:** `LoginUseCase` depende de `TokenIssuer` (interface em `application/ports/out/`), não de `JwtEncoder`/Nimbus diretamente — mesmo padrão já usado para `EmailGateway`. `JwtTokenIssuer` (adapter em `infrastructure/security/`) é a única classe que conhece `NimbusJwtEncoder`. Nenhum vazamento de infraestrutura para `application`/`domain`.
- **Anti-enumeração correta no login:** `LoginUseCase` lança a mesma exceção (`InvalidCredentialsException`, mesma mensagem) tanto para e-mail inexistente quanto para senha incorreta — não dá pista de qual dos dois falhou. `LoginUseCaseTest` cobre ambos os ramos explicitamente.
- **`LoginRequest.password` sem `@Size`:** decisão correta e documentada em `progress.md` — a política de senha (min 8/max 128) é responsabilidade de `register`/`reset-password`; login só precisa confirmar posse da senha já cadastrada.
- **Reaproveitamento do `AuthCookieHelper`** (de SI-02.3) tanto em `login` (`buildSetCookie`) quanto em `logout` (`buildClearCookie`) — sem duplicar a montagem de `ResponseCookie` no controller.
- **`GET /api/me` e `POST /api/auth/logout` exigem autenticação "de graça"**, sem código extra no controller — o `SecurityFilterChain` já nega tudo que não está na lista `permitAll()`, então basta *não* adicionar esses paths à lista. Simples e correto (KISS).
- **Testes de unidade rápidos e sem Spring context** (`LoginUseCaseTest`, `GetCurrentUserUseCaseTest`) — Mockito puro, aderente a `backend/CLAUDE.md` ("Unidade: sem DB, sem Spring context").
- **`AuthSessionE2ETest` usa Testcontainers PostgreSQL real** (não mocka o filtro de segurança) e cobre o fluxo ponta a ponta de fato: login emite cookie → cookie autentica `/api/me` → logout expira cookie. Nomenclatura 100% aderente a `given[Contexto]_when[Ação]_then[Resultado]`.
- **`GetCurrentUserUseCase` fora da tabela do plano, mas justificado:** o SI não listava esse Use Case explicitamente, mas era necessário para manter a convenção "um Use Case por ação" em vez de o controller acessar `UserRepository` diretamente — decisão registrada em `progress.md`, mesmo racional já usado em SI-02.7.

---

## Como proceder

1. **Aplicar CR-01 (bloqueante)** — remover `MeStubController` de `SecurityConfigIT` e portar os cenários de JWT expirado/assinatura errada para `AuthSessionE2ETest` (ou renomear o path do stub, menos recomendado). Rodar `./gradlew test` completo até confirmar `BUILD SUCCESSFUL`.
2. **Decidir explicitamente sobre CR-02** — não é bloqueante por precedente (mesma decisão de SI-02.4/07), mas registre em `progress.md` se o débito segue aceito indefinidamente ou se há um SI/fase alvo para resolvê-lo (ex.: antes da Fase 03, já que outras fases herdam o contrato de erro).
3. CR-03, CR-04, CR-05 são melhorias de qualidade (DRY/clareza semântica), aplicar se o tempo permitir — nenhum bloqueia o merge.
4. Após os ajustes, rodar `./gradlew test` completo (não só os testes do SI) e me acionar para o Round 2.

---

## Round 2

Verificação do que foi aplicado do Round 1:

| CR | Status |
|---|---|
| CR-01 (colisão `/api/me` × `MeStubController`) | **Aplicado** — `MeStubController` removido de `SecurityConfigIT`; os dois cenários "sem cookie" / "JWT válido" migraram para `AuthSessionE2ETest` (dados reais), e `SecurityConfigIT` ficou só com os dois cenários que exigem forjar o JWT manualmente (expirado, assinatura errada) — exatamente a opção 1 sugerida no Round 1. |
| CR-02 (`401` sem `ProblemDetail`) | **Aplicado** — `AuthenticationEntryPoint` customizado (`SecurityConfig#problemDetailAuthenticationEntryPoint`) registrado via `.oauth2ResourceServer(oauth2 -> oauth2.authenticationEntryPoint(...))`, serializando `ProblemDetail` (`title: "Unauthenticated"`, `Content-Type: application/problem+json`) com o `ObjectMapper` do contexto. `SecurityConfigIT` e `AuthSessionE2ETest` passaram a asserir `content().contentType(...)` + `jsonPath("$.title")` nesse caminho, não só o status. |
| CR-03 (chave HMAC duplicada) | **Aplicado** — `jwtSigningKey()` privado extraído em `SecurityConfig`, reaproveitado por `jwtDecoder()` e `jwtEncoder()`. |
| CR-04 (`InvalidCredentialsException` mal empregada) | **Aplicado** — nova `UnauthenticatedException` (`domain/exceptions/`) + handler dedicado em `GlobalExceptionHandler` (401, `title: "Unauthenticated"`); `GetCurrentUserUseCase` passou a lançá-la. Coberto por `GlobalExceptionHandlerIT` (stub `/test/unauthenticated`), seguindo o padrão já existente de um stub por exceção nesse arquivo. |
| CR-05 (records duplicados) | **Aplicado** — `RegisterResponse`/`LoginResponse`/`MeResponse` consolidados em `UserResponse`, reaproveitado por `register`, `login` e `me`. |

**Validação empírica** (suíte completa, não só os testes do SI):

```
./gradlew test → BUILD SUCCESSFUL
90 tests, 0 failures, 0 errors (era 90/4 falhas no Round 1)

SecurityConfigIT: tests="2" failures="0" (era tests="4" failures="4")
AuthSessionE2ETest: tests="6" failures="0" (ganhou givenNoCookie_whenLogout_thenReturns401WithUnauthenticatedProblem)
GlobalExceptionHandlerIT: tests="9" failures="0" (ganhou givenUnauthenticated_whenThrown_thenReturns401WithDetail)
```

O CR-01 (bloqueante) está resolvido e verificado — build volta a ficar verde. Nenhuma das correções aplicadas introduziu regressão nos outros 79 testes pré-existentes da suíte. Dois pontos novos, ambos de severidade baixa e não bloqueantes, nascidos da própria correção do CR-02/CR-04 — registro abaixo.

---

### CR-06 — Montagem do `ProblemDetail` "Unauthenticated" duplicada entre `SecurityConfig` e `GlobalExceptionHandler` 💡 SUGESTÃO

**Arquivos:** `SecurityConfig.java:59-67` (`problemDetailAuthenticationEntryPoint`), `GlobalExceptionHandler.java:100-106` (`handleUnauthenticated`)

```java
// SecurityConfig.java — caminho do Spring Security (sem cookie / JWT inválido)
ProblemDetail body = ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, "Authentication required");
body.setTitle("Unauthenticated");
```

```java
// GlobalExceptionHandler.java — caminho do domínio (JWT válido, usuário não existe mais)
ProblemDetail body = ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, ex.getMessage());
body.setTitle("Unauthenticated");
```

Os dois caminhos produzem o mesmo `status`/`title` para o mesmo `errorCode UNAUTHENTICATED` do `### Error Catalog`, mas em dois lugares fisicamente distintos — inevitável, já que o `AuthenticationEntryPoint` roda no `ExceptionTranslationFilter` (antes do `DispatcherServlet`) e não pode passar por `@RestControllerAdvice`. Isso já era esperado. O ponto é só o `"Unauthenticated"` literal repetido duas vezes: se amanhã o time decidir pagar o débito do CR-12 (adicionar `code`/`errorCode` machine-readable ao `ProblemDetail`), há dois lugares para lembrar de atualizar em sincronia. Baixo custo para extrair uma constante compartilhada (ex.: `SecurityConstants.UNAUTHENTICATED_TITLE` ou um pequeno `ProblemDetails.unauthenticated(String detail)` estático) — não bloqueia, é só reduzir o risco de drift entre os dois títulos no futuro.

---

### CR-07 — `UnauthenticatedException` vaza o `id` interno do usuário no corpo da resposta 401 💡 SUGESTÃO

**Arquivo:** `GetCurrentUserUseCase.java:19-22`

```java
public User execute(UUID userId) {
    return userRepository.findById(userId)
            .orElseThrow(() -> new UnauthenticatedException("User not found for id: " + userId));
}
```

Como `GlobalExceptionHandler#handleUnauthenticated` usa `ex.getMessage()` diretamente como `detail` do `ProblemDetail`, o cenário "sessão órfã" (JWT válido, usuário deletado) responde `401` com `detail: "User not found for id: 3fa85f64-...` — expõe o UUID interno do usuário e uma frase de debug interna no corpo público da resposta. Compare com o caminho irmão do mesmo `errorCode UNAUTHENTICATED` (o `AuthenticationEntryPoint` do CR-02), que usa a mensagem genérica `"Authentication required"`, e com o padrão já estabelecido para erros não-acionáveis pelo cliente (`handleAccessDenied` → `"Access denied"`, `handleGenericException` → `"An unexpected error occurred"` — nenhum dos dois ecoa detalhe interno).

Impacto real é baixo (exige um JWT já validamente assinado apontando para um `id` que não existe mais — não dá para forjar isso sem o segredo HMAC), mas quebra a convenção de mensagens genéricas do restante do handler e não agrega nada ao cliente (ele não pode fazer nada com o `id` interno de volta). Sugestão: `new UnauthenticatedException("Authentication required")` (mensagem genérica, igual ao `AuthenticationEntryPoint`), mantendo o `id` só em log interno se necessário para auditoria.

---

### CR-08 — `SecurityConfig` acumulou 5 responsabilidades; o novo `AuthenticationEntryPoint` quebra o padrão já estabelecido pelo próprio codebase (SRP) 💡 SUGESTÃO

**Arquivo:** `SecurityConfig.java:41-67`

Passada dedicada de SOLID/Clean Architecture sobre todo o SI-02.8 (não só o diff do Round 2), usando os critérios de `clean-architecture.md` e `software-architecture.md`. A maior parte do código está bem alinhada (ver "Pontos positivos" abaixo, ampliados). O único ponto novo, de baixa severidade:

```java
public class SecurityConfig {
    private SecretKey jwtSigningKey() { ... }        // (1) derivação de chave
    @Bean public JwtDecoder jwtDecoder() { ... }       // (2) decodificação
    @Bean public JwtEncoder jwtEncoder() { ... }       // (3) codificação
    @Bean public AuthenticationEntryPoint problemDetailAuthenticationEntryPoint(...) { ... }  // (4) serialização de erro HTTP
    @Bean public SecurityFilterChain securityFilterChain(...) { ... }  // (5) política de autorização
}
```

`SecurityConfig` já acumulava (2)/(3)/(5) desde SI-02.3/02.8 — aceitável para uma classe `@Configuration` de segurança, que tipicamente agrega beans relacionados. Mas o próprio codebase já estabeleceu o padrão para "coisas que reagem a requests" ganharem classe própria: `CookieBearerTokenResolver` (SI-02.3) é um `@Component` isolado em `infrastructure/security/CookieBearerTokenResolver.java`, não um bean-lambda dentro de `SecurityConfig`. O novo `problemDetailAuthenticationEntryPoint` (4) — que tem uma responsabilidade completamente distinta das outras quatro (montar e serializar um corpo JSON de erro, não configurar JWT/autorização) — deveria seguir o mesmo padrão: `ProblemDetailAuthenticationEntryPoint.java`, um `@Component implements AuthenticationEntryPoint`, injetado como qualquer outro bean em `securityFilterChain(...)`. Não bloqueante — a versão atual funciona e é pequena — mas é o tipo de inconsistência que, se repetida em SI-02.9 (`forgot-password`/`reset-password`, que também mexe em `SecurityConfig`/erros), tende a fazer a classe crescer sem limite.

---

## Pontos positivos observados (Round 2 — complemento da varredura SOLID/Clean Arch)

- **DIP corretamente aplicado no port novo:** `TokenIssuer` (Porta de Saída em `application/ports/out/`) + `JwtTokenIssuer` (Adaptador Orientado, `infrastructure/security/`) seguem à risca "Padrões Obrigatórios de Avaliação" de `clean-architecture.md` — `LoginUseCase` não importa Nimbus/`JwtEncoder` em nenhum momento, só a abstração.
- **Isolamento de DTO respeitado:** `AuthController` nunca serializa `User` diretamente; `UserResponse` é sempre um whitelist explícito (`id`, `email`, `name`) — `passwordHash`/`emailConfirmed`/`createdAt` nunca cruzam a fronteira HTTP, mesmo com a entidade completa disponível no controller.
- **`LoginUseCase` usar `PasswordEncoder` (Spring Security) diretamente na camada de aplicação** é, a rigor, uma dependência de framework fora do núcleo — mas é uma convenção já avaliada e aceita explicitamente em `S6_code-review.md` (linha 106, para `RegisterUserUseCase`) como "separação de camadas correta". `LoginUseCase` só mantém consistência com essa decisão prévia; não é um desvio novo introduzido por este SI.
- **KISS mantido mesmo sob pressão de correção:** o `AuthenticationEntryPoint` novo (CR-08) resolve o gap do CR-02 em ~6 linhas de lambda, sem introduzir uma hierarquia de classes desnecessária — o problema apontado em CR-08 é de organização/local, não de complexidade acidental.

---

## Conclusão do Round 2

**SI-02.8 aprovado.** O único achado bloqueante do Round 1 (CR-01) foi corrigido corretamente e a correção foi validada com testes reais, não apenas leitura estática — suíte completa voltou a `90/90`, sem regressão nos testes de SIs anteriores. As quatro sugestões do Round 1 (CR-02 a CR-05) também foram todas aplicadas, incluindo a criação de uma exceção de domínio dedicada (`UnauthenticatedException`) que não era estritamente exigida. Uma varredura dedicada de SOLID/Clean Architecture/KISS/DRY sobre a íntegra do SI (não só o diff deste round) não encontrou violações da Regra da Dependência, problemas de DIP/ISP, ou vazamento de entidade para a borda HTTP. Os três pontos registrados (CR-06, CR-07, CR-08) são observações de baixa severidade — nenhum bloqueia o merge.

## Como proceder (Round 2)

1. Nenhuma ação obrigatória para fechar SI-02.8.
2. Opcional: CR-06 (constante/helper compartilhado para o título "Unauthenticated"), CR-07 (mensagem genérica em `UnauthenticatedException` em vez de vazar o `id` interno) e CR-08 (extrair `ProblemDetailAuthenticationEntryPoint` para sua própria classe, seguindo o padrão de `CookieBearerTokenResolver`) — baixo custo, podem entrar junto com SI-02.9, que também toca `SecurityConfig`/`GlobalExceptionHandler`.
3. Commitar SI-02.8, incluindo este `S8_code-review.md`.

---

## Round 3

Verificação do que foi aplicado do Round 2 (opcionais CR-06/07/08 — nenhum bloqueava, mas os três foram atacados):

| CR | Status |
|---|---|
| CR-06 (título "Unauthenticated" duplicado) | **Aplicado, com ressalva — ver CR-09.** Em vez de uma constante neutra, a duplicação foi resolvida com `public static final String TITLE = "Unauthenticated"` dentro da própria `UnauthenticatedException` (domínio), referenciada tanto por `GlobalExceptionHandler` quanto pelo novo `ProblemDetailAuthenticationEntryPoint`. |
| CR-07 (`id` interno vazado no `detail`) | **Aplicado** — `GetCurrentUserUseCase` agora lança `new UnauthenticatedException("Authentication required")`, mensagem genérica, idêntica (literal) à usada por `ProblemDetailAuthenticationEntryPoint`. UUID não aparece mais no corpo da resposta. |
| CR-08 (`AuthenticationEntryPoint` deveria ser classe própria) | **Aplicado exatamente como sugerido** — novo `infrastructure/security/ProblemDetailAuthenticationEntryPoint.java`, `@Component implements AuthenticationEntryPoint`, mesmo padrão de `CookieBearerTokenResolver`. `SecurityConfig` voltou a ter só `jwtDecoder`/`jwtEncoder`/`jwtSigningKey`/`securityFilterChain` — a responsabilidade de serializar o erro HTTP saiu da classe de configuração. |

**Validação empírica** (build limpo, não incremental — `./gradlew clean test`):

```
./gradlew clean test → BUILD SUCCESSFUL in 36s
90 tests, 0 failures, 0 errors
```

Nenhuma regressão. CR-07 e CR-08 foram resolvidos exatamente como sugerido, sem ressalvas. CR-06 foi resolvido de um jeito que elimina a duplicação literal mas introduz um acoplamento novo — registrado abaixo.

---

### CR-09 — `UnauthenticatedException.TITLE` faz uma constante de apresentação HTTP vazar para o domínio, e acopla `ProblemDetailAuthenticationEntryPoint` a uma exceção que ele nunca lança 💡 SUGESTÃO

**Arquivos:** `UnauthenticatedException.java:4`, `ProblemDetailAuthenticationEntryPoint.java:31`, `GlobalExceptionHandler.java:103`

```java
// domain/exceptions/UnauthenticatedException.java
public class UnauthenticatedException extends RuntimeException {
    public static final String TITLE = "Unauthenticated";   // ← wording de ProblemDetail (RFC 7807) dentro do domínio
    ...
}
```

```java
// infrastructure/security/ProblemDetailAuthenticationEntryPoint.java
body.setTitle(UnauthenticatedException.TITLE);   // nunca lança nem captura UnauthenticatedException
```

```java
// interfaces/advice/GlobalExceptionHandler.java
@ExceptionHandler(UnauthenticatedException.class)
public ResponseEntity<ProblemDetail> handleUnauthenticated(UnauthenticatedException ex) {
    ...
    body.setTitle(UnauthenticatedException.TITLE);   // este uso é legítimo — o handler existe para traduzir essa exceção
}
```

O `GlobalExceptionHandler` referenciar `UnauthenticatedException.TITLE` é legítimo — a função inteira dessa classe é traduzir exceções de domínio para `ProblemDetail`, então ler uma constante da própria exceção que está tratando é natural. O problema é o outro lado: `ProblemDetailAuthenticationEntryPoint` **nunca lança, captura ou de qualquer forma lida com `UnauthenticatedException`** — ele reage a `AuthenticationException` do Spring Security (JWT ausente/expirado/assinatura errada), disparada pelo `ExceptionTranslationFilter` **antes** de qualquer código de domínio rodar. São dois problemas de naturezas diferentes (autenticação da requisição vs. sessão válida apontando para um usuário que não existe mais) que hoje só coincidem porque produzem o mesmo texto de `title` na resposta.

Ao importar `com.fcstreamtube.domain.exceptions.UnauthenticatedException` só para ler uma `String` estática, `ProblemDetailAuthenticationEntryPoint` cria uma dependência de compilação com uma classe de domínio que não tem nenhuma relação causal com ele — e, na direção oposta, `UnauthenticatedException` (Entidade/regra de negócio, pela definição do `clean-architecture.md`: "não deve se importar com formato de apresentação") passa a carregar conhecimento de RFC 7807 (`title` é literalmente um campo do formato de resposta HTTP, não um conceito de domínio). Isso não quebra a Regra da Dependência em sentido estrito (infra pode importar domínio; a seta aponta pra dentro), mas é o tipo de acoplamento acidental que a regra existe para evitar: se amanhã `UnauthenticatedException` for dividida em duas exceções mais específicas (ex.: `OrphanedSessionException` vs. algo mais genérico), alguém vai precisar lembrar de mexer em `ProblemDetailAuthenticationEntryPoint` por um motivo que não tem nada a ver com a responsabilidade dele.

**Sugestão:** duas opções, ambas melhores que o estado atual:

1. **Mais simples (recomendada) — aceitar a duplicação do literal.** O CR-06 original já reconhecia que os dois textos "vivem em dois lugares fisicamente distintos" por necessidade arquitetural (um roda no filtro de segurança, o outro no `@RestControllerAdvice`) — nesse caso, repetir a `String` literal `"Unauthenticated"` nos dois arquivos é uma duplicação inofensiva (nunca muda independentemente, é só uma palavra), e é mais barata do que a acoplagem introduzida agora. "Um pouco de duplicação é mais barato que a abstração errada" se aplica bem aqui.
2. **Se o time realmente quiser eliminar a duplicação:** mover a constante para fora do domínio — um pequeno `interfaces/advice/ProblemTitles.java` (camada que já é dona do vocabulário de apresentação de erros) com `public static final String UNAUTHENTICATED = "Unauthenticated"`, referenciado tanto por `GlobalExceptionHandler` quanto por `ProblemDetailAuthenticationEntryPoint`. Isso mantém `UnauthenticatedException` livre de qualquer conhecimento de HTTP/RFC 7807.

Não bloqueante — funciona corretamente e os 90 testes passam — mas vale corrigir antes que outro SI (ex.: SI-02.9, que vai precisar do mesmo padrão `INVALID_TOKEN`/`410`) copie esse mesmo molde e espalhe constantes de apresentação HTTP por dentro de mais exceções de domínio.

---

## Conclusão do Round 3

**SI-02.8 segue aprovado — nenhum achado bloqueante.** CR-07 e CR-08 foram resolvidos exatamente como sugerido, sem ressalvas. CR-06 foi resolvido de forma funcional (elimina a duplicação literal, suíte 90/90 sem regressão), mas trocou uma duplicação inofensiva por um acoplamento entre `domain/exceptions` e um componente de `infrastructure/security` que não tem relação causal com a exceção — CR-09, novo, não bloqueante.

## Como proceder (Round 3)

1. Nenhuma ação obrigatória — SI-02.8 pode ser commitado como está.
2. Opcional: CR-09 — mover `TITLE` para fora de `UnauthenticatedException` (ideal: aceitar a duplicação do literal, per opção 1; ou um `ProblemTitles` em `interfaces/advice`, per opção 2). Vale resolver antes de SI-02.9 replicar o mesmo padrão para `INVALID_TOKEN`.
3. Commitar SI-02.8, incluindo este `S8_code-review.md`.
