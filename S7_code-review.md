# Code Review — SI-02.7: Confirmação de conta (GET /api/auth/confirm + POST /api/auth/resend-confirmation)

## Escopo

Arquivos não commitados em `feature/user-auth-02` referentes ao SI-02.7:

| Arquivo | Tipo |
|---|---|
| `backend/src/main/java/com/fcstreamtube/application/usecases/ConfirmAccountUseCase.java` | novo |
| `backend/src/main/java/com/fcstreamtube/application/usecases/ResendConfirmationUseCase.java` | novo |
| `backend/src/test/java/com/fcstreamtube/application/usecases/ConfirmAccountUseCaseTest.java` | novo |
| `backend/src/test/java/com/fcstreamtube/application/usecases/ResendConfirmationUseCaseTest.java` | novo |
| `backend/src/test/java/com/fcstreamtube/auth/AuthConfirmE2ETest.java` | novo |
| `backend/src/main/java/com/fcstreamtube/domain/repositories/UserRepository.java` | modificado (`findById`) |
| `backend/src/main/java/com/fcstreamtube/infrastructure/persistence/repositories/UserRepositoryAdapter.java` | modificado (`findById`) |
| `backend/src/main/java/com/fcstreamtube/interfaces/controllers/AuthController.java` | modificado (`confirm`, `resendConfirmation`) |
| `docs/phases/phase-02-user-auth/progress.md` | modificado |

`./gradlew compileJava compileTestJava` passa sem erros. Suíte do SI (`ConfirmAccountUseCaseTest` + `ResendConfirmationUseCaseTest` + `AuthConfirmE2ETest`) → 13 testes, 0 falhas.

---

## Round 1

### CR-01 — `GET /api/auth/confirm` com `token` vazio/ausente não segue o contrato `VALIDATION_ERROR` estabelecido em SI-02.4 ⚠️ MAIOR

**Arquivos:** `AuthController.java:52-56`, `GlobalExceptionHandler.java` (nenhum handler cobre este caminho)

```java
@GetMapping("/confirm")
@ResponseStatus(HttpStatus.NO_CONTENT)
public void confirm(@RequestParam("token") @NotBlank String token) {
    confirmAccountUseCase.execute(token);
}
```

O `### API Contracts → GET /api/auth/confirm` de `phase-02-user-auth.md` exige `400 VALIDATION_ERROR` quando o parâmetro `token` está ausente ou vazio, no mesmo formato `ProblemDetail` usado no resto da API (`title: "Validation Error"`, `invalidFields`). O `@NotBlank` no parâmetro é validado automaticamente pelo Spring MVC (Spring Framework 6.1+/Boot 3.5.3 já faz method validation em `@RequestMapping` sem precisar de `@Validated` na classe — verificado), mas a exceção resultante (`HandlerMethodValidationException` para o valor vazio; `MissingServletRequestParameterException` para o parâmetro ausente) **não é interceptada por nenhum handler de `GlobalExceptionHandler`**, então cai no comportamento default do `ResponseEntityExceptionHandler` — que devolve um `ProblemDetail` genérico do Spring, fora do padrão do projeto.

**Validação empírica** (subi o contexto com Testcontainers e inspecionei a resposta real):

```
GET /api/auth/confirm?token=
→ 400 {"type":"about:blank","title":"Bad Request","status":400,"detail":"Validation failure","instance":"/api/auth/confirm"}

GET /api/auth/confirm   (sem query param)
→ 400 {"type":"about:blank","title":"Bad Request","status":400,"detail":"Required parameter 'token' is not present.","instance":"/api/auth/confirm"}
```

Comparar com o formato usado em todo o resto da API para `VALIDATION_ERROR` (`handleMethodArgumentNotValid`, `GlobalExceptionHandler.java:31-46`): `title: "Validation Error"`, `detail: "Request body validation failed"`, extensão `invalidFields`. O `title: "Bad Request"` genérico quebra a consistência do contrato RFC 7807 herdado pelas Fases 03–07 (`user-auth/TD-04`), e o cliente Angular (`ErrorHandlerService`, SI-02.11) que vai depender de `invalidFields` para popular `mat-error` não terá esse campo neste endpoint. Nenhum teste do branch cobre esse caminho (nem `AuthConfirmE2ETest`, nem o spec `auth-confirm.plan.md`, listam um cenário de token vazio/ausente).

**Solução:** sobrescrever os dois handlers correspondentes em `GlobalExceptionHandler`, reaproveitando o padrão já usado em `handleMethodArgumentNotValid`:

```java
@Override
protected ResponseEntity<Object> handleHandlerMethodValidationException(
        HandlerMethodValidationException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
    return buildValidationProblem(ex, status, headers, request);
}

@Override
protected ResponseEntity<Object> handleMissingServletRequestParameter(
        MissingServletRequestParameterException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
    return buildValidationProblem(ex, status, headers, request);
}
```

extraindo a montagem do `ProblemDetail` (título "Validation Error", `invalidFields`) do corpo atual de `handleMethodArgumentNotValid` para um método privado compartilhado — evita duplicar a lógica entre os três handlers (DRY). Adicionar um teste em `AuthConfirmE2ETest` (ou `GlobalExceptionHandlerIT`) cobrindo `GET /api/auth/confirm` sem `token` / com `token` vazio → `400` + `title: "Validation Error"`.

---

### CR-02 — Regra de validade do token (`EMAIL_CONFIRMATION`, não usado, não expirado) vive apenas como código imperativo no Use Case, e será duplicada literalmente em SI-02.9 💡 SUGESTÃO

**Arquivo:** `ConfirmAccountUseCase.java:26-36`

```java
UserToken token = userTokenRepository.findByToken(tokenValue)
        .filter(t -> t.type() == UserTokenType.EMAIL_CONFIRMATION)
        .orElseThrow(() -> new InvalidTokenException("Confirmation token not found"));

if (token.usedAt() != null) {
    throw new InvalidTokenException("Confirmation token already used");
}
if (token.expiresAt().isBefore(Instant.now())) {
    throw new InvalidTokenException("Confirmation token expired");
}
```

`UserToken` (`domain/entities/UserToken.java`) é hoje um record puramente anêmico — sem nenhum comportamento. A regra "token válido = tipo esperado + não usado + não expirado" é uma regra de negócio de domínio (per `clean-architecture.md → Camadas do Sistema → Entidades`: "encapsulam as regras de negócio globais/corporativas"), mas está implementada como `if`s soltos dentro do Use Case. O `Dependency Map` de `phase-02-user-auth.md` já deixa explícito que `SI-02.9` (`ResetPasswordUseCase`) vai precisar exatamente da mesma validação para tokens `PASSWORD_RESET` — não é uma duplicação hipotética, é uma duplicação já prevista no plano.

**Solução (não bloqueante, mas mais barata de fazer agora do que depois de SI-02.9 já duplicar):** mover a regra para o próprio `UserToken`:

```java
public record UserToken(UUID id, UUID userId, String tokenValue, UserTokenType type,
                         Instant expiresAt, Instant usedAt) {

    public boolean isValidFor(UserTokenType expectedType, Instant now) {
        return type == expectedType && usedAt == null && expiresAt.isAfter(now);
    }
}
```

`ConfirmAccountUseCase` passaria a fazer `userTokenRepository.findByToken(tokenValue).filter(t -> t.isValidFor(EMAIL_CONFIRMATION, Instant.now())).orElseThrow(...)`. Isso elimina a duplicação futura de uma vez, sem exigir uma classe de serviço extra — mantém KISS.

---

### CR-03 — E-mail de reenvio disparado antes do commit da transação em `ResendConfirmationUseCase`, mesmo risco residual já aceito como CR-07 em SI-02.6 💡 SUGESTÃO

**Arquivo:** `ResendConfirmationUseCase.java:36-53`

```java
@Transactional
public void execute(String email) {
    userRepository.findByEmail(email)
            .filter(user -> !user.emailConfirmed())
            .ifPresent(this::issueNewConfirmationToken);
}

private void issueNewConfirmationToken(User user) {
    userTokenRepository.deleteByUserIdAndType(user.id(), UserTokenType.EMAIL_CONFIRMATION);
    ...
    userTokenRepository.save(new UserToken(null, user.id(), tokenValue, UserTokenType.EMAIL_CONFIRMATION, expiresAt, null));

    String confirmationUrl = baseUrl + "/api/auth/confirm?token=" + tokenValue;
    emailGateway.sendConfirmationEmail(user.email(), confirmationUrl);   // @Async — dispara antes do commit
}
```

`UserTokenRepositoryAdapter.save()` usa `jpaRepository.save(...)` (sem flush), então o `INSERT` do novo token só acontece no commit — que só ocorre depois que `execute()` retorna, ou seja, **depois** que `sendConfirmationEmail` (assíncrono) já foi disparado. Se o commit falhar por qualquer motivo entre o `save` do token e o fim da transação, o usuário recebe um e-mail com um link para um token que nunca foi persistido. É exatamente o mesmo padrão de risco documentado e conscientemente aceito como **CR-07 (não bloqueante)** no `S6_code-review.md` para `RegisterUserUseCase` — trago aqui apenas para registro/consistência, não como bloqueio novo.

Adicionalmente (mesma causa raiz): não há constraint no banco que garanta "no máximo um token `EMAIL_CONFIRMATION` ativo por usuário". Duas chamadas concorrentes de `resend-confirmation` para o mesmo e-mail podem, em tese, resultar em dois tokens válidos simultâneos (cada `deleteByUserIdAndType` só enxerga o que já foi commitado antes de si). Cenário de probabilidade muito baixa (exige duas requisições de reenvio simultâneas para o mesmo usuário) e sem impacto de segurança (ambos os tokens continuam sendo de posse exclusiva de quem recebe o e-mail) — não bloqueia o merge.

**Sugestão (opcional):** se/quando o time atacar o CR-07 do SI-02.6 (ex.: mover o disparo de e-mail para um listener `@TransactionalEventListener(phase = AFTER_COMMIT)`), aplicar a mesma solução aqui ao mesmo tempo, já que o gatilho é idêntico.

---

## Pontos positivos observados

- Separação de camadas correta: `ConfirmAccountUseCase` e `ResendConfirmationUseCase` dependem só de interfaces de domínio (`UserRepository`, `UserTokenRepository`, `EmailGateway`) — nenhum import de `infrastructure`/`controller`. `UserRepository.findById` foi adicionado corretamente como método de contrato de domínio, não vazando tipos de infraestrutura.
- Resposta neutra do reenvio de confirmação implementada corretamente: `ResendConfirmationUseCase.execute` não lança exceção para e-mail inexistente nem para usuário já confirmado (`.filter(...).ifPresent(...)`), então o controller sempre retorna `202` — preserva anti-enumeração, consistente com `user-auth/TD-03`.
- `@Transactional` presente em ambos os Use Cases desde o primeiro commit deste SI (ao contrário de SI-02.6, que precisou de rounds de review para chegar lá) — bom sinal de que o aprendizado do SI anterior foi incorporado.
- TDD seguido de fato: `progress.md` registra o ciclo RED (13 testes falhando por comportamento) → GREEN, e os testes unitários (`ConfirmAccountUseCaseTest`, `ResendConfirmationUseCaseTest`) cobrem exatamente as ramificações de negócio (token de tipo errado, expirado, já usado, usuário já confirmado, e-mail desconhecido) com Mockito puro — rápidos, sem Spring context, aderentes ao FIRST.
- `AuthConfirmE2ETest` usa Testcontainers PostgreSQL real (não H2) e `@MockitoBean` para `EmailGateway` — mesmo padrão já estabelecido em SI-02.5/SI-02.6, sem uso de API deprecada (`@MockBean`).
- `UserToken` reconstruído via `new UserToken(...)` com todos os campos no `ConfirmAccountUseCase` (imutabilidade preservada) segue o mesmo padrão dos records já usados nos SIs anteriores — nenhum setter mutável reintroduzido.
- Nomenclatura de testes 100% aderente ao padrão `given[Contexto]_when[Ação]_then[Resultado]` do `backend/CLAUDE.md`, nos três arquivos novos.
- `ResendConfirmationRequest` no `AuthController` reaproveita exatamente as mesmas anotações de validação (`@NotBlank @Email @Size(max = 255)`) já usadas em `RegisterRequest.email` — sem inventar uma nova convenção.

---

## Como proceder

1. Aplicar **CR-01** (bloqueante — quebra o contrato de erro documentado e testável) antes do commit deste SI.
2. Avaliar **CR-02** — mover a validade do token para `UserToken` agora é mais barato do que depois de SI-02.9 duplicar a mesma lógica para `PASSWORD_RESET`.
3. **CR-03** é opcional/informativo — mesma decisão de risco já aceita em SI-02.6 (CR-07); não bloqueia.
4. Após os ajustes, rodar `./gradlew test` completo e me acionar para o Round 2.

---

## Round 2

Verificação do que foi aplicado do Round 1:

| CR | Status |
|---|---|
| CR-01 (contrato `VALIDATION_ERROR` em `GET /api/auth/confirm`) | Aplicado — `GlobalExceptionHandler` ganhou overrides de `handleHandlerMethodValidationException` (token vazio) e `handleMissingServletRequestParameter` (token ausente), com a montagem do `ProblemDetail` extraída para o método privado `validationProblem(...)`, reaproveitado pelos três handlers de validação (`handleMethodArgumentNotValid` incluso) — elimina a duplicação apontada na sugestão de solução do CR-01. Dois testes novos em `AuthConfirmE2ETest` (`givenMissingToken_...`, `givenBlankToken_...`) cobrem o caminho. |
| CR-02 (regra de validade do token no domínio) | Aplicado — `UserToken` deixou de ser record anêmico: ganhou `isUsed()`, `isExpired(Instant now)` e `isValidFor(UserTokenType, Instant)`, com `now` recebido por parâmetro (não lido internamente via `Instant.now()`) — mantém a entidade pura e testável sem dependência oculta de tempo. Coberto por 6 testes novos em `UserTokenTest` (unidade pura de domínio, sem mocks). |
| CR-03 (e-mail antes do commit) | Não aplicado — decisão consciente, documentada em `progress.md` como "DÉBITO TÉCNICO (aceito, não bloqueante)", com o mesmo racional do CR-07 de SI-02.6 e a proposta de resolver os dois use cases juntos quando o `@TransactionalEventListener(phase = AFTER_COMMIT)` for adotado. Correto não ter mexido — eu havia classificado como opcional no Round 1. |

**Validação empírica** (não apenas leitura estática): rodei a suíte real com Testcontainers/OrbStack.

```
./gradlew compileJava compileTestJava → BUILD SUCCESSFUL
./gradlew test (suíte completa do backend) → 80 testes, 0 falhas, 0 erros
```

Inspecionei também a resposta real dos dois cenários do CR-01 via `AuthConfirmE2ETest` — ambos batem exatamente com o contrato do resto da API (`title: "Validation Error"`, `invalidFields.token` presente, `Content-Type: application/problem+json`), fechando a inconsistência relatada no Round 1.

Não foram encontrados novos problemas de correção, regressão ou aderência às boas práticas nesta rodada — as duas correções aplicadas (CR-01, CR-02) não introduziram efeitos colaterais em nenhum dos 80 testes da suíte. Um ponto residual, bem menor, fica registrado abaixo apenas como observação — não bloqueia o merge.

---

### CR-04 — `UserToken.isValidFor(...)` ainda não tem chamador em código de produção 💡 SUGESTÃO

**Arquivo:** `UserToken.java:23-25`

```java
public boolean isValidFor(UserTokenType expectedType, Instant now) {
    return type == expectedType && !isUsed() && !isExpired(now);
}
```

`ConfirmAccountUseCase` optou pela variante granular (`isUsed()` + `isExpired()` separados) para preservar as três mensagens de erro distintas ("not found" / "already used" / "expired") — decisão correta e bem documentada em `progress.md`. Como consequência, `isValidFor` hoje só é exercitado por `UserTokenTest`; não há nenhum caller em `application`/`interfaces`. Isso é YAGNI em sentido estrito (código de produção sem consumidor ainda), mas é uma antecipação barata e já prevista no `Dependency Map` da fase para `SI-02.9` (`ResetPasswordUseCase` vai precisar validar tokens `PASSWORD_RESET` da mesma forma) — não chega a ser um problema real, é só um lembrete.

**Não é uma ação necessária agora.** Registro apenas para que, ao implementar SI-02.9, o método seja de fato conectado a um caller (evitando que fique como dead code permanente caso o fluxo de reset opte por outra abordagem).

---

## Conclusão do Round 2

SI-02.7 está aprovado. Os dois achados bloqueante/acionável do Round 1 (CR-01, CR-02) foram corrigidos corretamente e validados com testes reais (incluindo verificação empírica do formato de resposta, não apenas leitura estática). CR-03 permanece como débito técnico consciente e documentado, sem ação necessária. O único ponto novo (CR-04) é uma observação de baixíssima severidade, não bloqueante.

## Como proceder (Round 2)

1. Nenhuma ação obrigatória para fechar SI-02.7.
2. Opcional: ao implementar SI-02.9, conectar `UserToken.isValidFor(PASSWORD_RESET, ...)` a um caller real em `ResetPasswordUseCase` (CR-04).
3. Commitar SI-02.7, incluindo este `S7_code-review.md`.
