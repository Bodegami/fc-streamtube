# Code Review — SI-02.6: Cadastro de usuário (POST /api/auth/register)

## Escopo

Arquivos não commitados em `feature/user-auth-02` referentes ao SI-02.6:

| Arquivo | Tipo |
|---|---|
| `backend/src/main/java/com/fcstreamtube/application/usecases/RegisterUserUseCase.java` | novo |
| `backend/src/main/java/com/fcstreamtube/interfaces/controllers/AuthController.java` | novo |
| `backend/src/test/java/com/fcstreamtube/application/usecases/RegisterUserUseCaseTest.java` | novo |
| `backend/src/test/java/com/fcstreamtube/interfaces/controllers/RegisterControllerIT.java` | novo |
| `backend/src/test/java/com/fcstreamtube/auth/AuthRegisterE2ETest.java` | novo |
| `backend/src/main/resources/application.yml` | modificado (`app.base-url`) |
| `backend/CLAUDE.md` | modificado (referência ao CLAUDE.md de projeto) |
| `docs/phases/phase-02-user-auth/progress.md` | modificado |

`./gradlew compileJava compileTestJava` passa sem erros.

---

## Round 1

### CR-01 — Condição de corrida no cadastro: e-mail duplicado concorrente pode retornar 500 em vez de 409 ⚠️ MAIOR

**Arquivo:** `RegisterUserUseCase.java:41-47`

```java
if (userRepository.existsByEmail(email)) {
    throw new EmailAlreadyExistsException("Email already registered: " + email);
}
...
User savedUser = userRepository.save(user);
```

O check-then-act (`existsByEmail` → `save`) não é atômico. Duas requisições concorrentes com o mesmo e-mail podem ambas passar pelo `existsByEmail` antes de qualquer `save` commitar; a segunda inserção viola a constraint `unique` de `users.email` (migration `V2`) e lança `DataIntegrityViolationException`. `GlobalExceptionHandler` (SI-02.4) não mapeia essa exceção — ela cai no handler genérico `Exception.class` e retorna `500`, não o `409 EMAIL_ALREADY_EXISTS` exigido pela acceptance criteria de SI-02.6 ("`POST /api/auth/register` com e-mail já cadastrado retorna `409`").

**Solução:** capturar a violação de constraint e traduzir para o erro de domínio no próprio use case:

```java
try {
    savedUser = userRepository.save(user);
} catch (DataIntegrityViolationException ex) {
    throw new EmailAlreadyExistsException("Email already registered: " + email, ex);
}
```

Adicionar um teste cobrindo esse caminho (ex.: chamar `execute` duas vezes com `existsByEmail` mockado para `false` nas duas chamadas, simulando a corrida, e assertar que a segunda lança `EmailAlreadyExistsException`).

---

### CR-02 — Ausência de fronteira transacional entre persistir o usuário e emitir o token de confirmação ⚠️ MAIOR

**Arquivo:** `RegisterUserUseCase.java:47-56`

`userRepository.save(user)` e `userTokenRepository.save(confirmationToken)` são duas chamadas de repositório independentes, sem `@Transactional` envolvendo `execute`. Se a segunda falhar (ex.: erro transiente de conexão), o usuário já foi persistido e commitado, mas nenhum `user_tokens` de confirmação existe — o cliente recebe `500`, e uma nova tentativa de cadastro com o mesmo e-mail retornará incorretamente `409 EMAIL_ALREADY_EXISTS`, sem o usuário ter qualquer caminho para confirmar a conta (o fluxo de reenvio ainda não existe neste branch).

**Solução:** anotar `RegisterUserUseCase.execute` com `@Transactional`, garantindo que a criação do `User` e do `UserToken` sejam atômicas:

```java
@Transactional
public User execute(String name, String email, String rawPassword) { ... }
```

O disparo do e-mail via `EmailGateway` pode permanecer após a persistência — já é `@Async` e best-effort por design (SI-02.5), não precisa participar da transação.

---

### CR-03 — `RegisterControllerIT` duplica quase integralmente `AuthRegisterE2ETest` ⚠️ MENOR

**Arquivos:** `RegisterControllerIT.java`, `AuthRegisterE2ETest.java`

Ambos sobem `@SpringBootTest` + Testcontainers PostgreSQL próprios e verificam exatamente os mesmos fatos do caminho feliz (`201`, hash BCrypt, `email_confirmed=false`, token `EMAIL_CONFIRMATION` criado). `AuthRegisterE2ETest` é um superconjunto — cobre também os cenários de erro (`409`, `400`) exigidos pelo spec `backend/specs/auth-register.plan.md`. Manter os dois dobra o tempo de subida de container em CI para cobertura redundante, contrariando KISS/DRY.

**Solução:** remover `RegisterControllerIT.java` e manter apenas `AuthRegisterE2ETest.java` como a integração/E2E de SI-02.6 (é o `target_file` declarado no spec plan), ou — se a tabela de testes do `phase-02-user-auth.md` exigir formalmente um arquivo de IT separado — consolidar todo o conteúdo em um único arquivo para eliminar a duplicação.

---

### CR-04 — Nomenclatura dos testes de `AuthRegisterE2ETest` não segue o padrão Given-When-Then do projeto ⚠️ MENOR

**Arquivo:** `AuthRegisterE2ETest.java`

`backend/CLAUDE.md` define a convenção `given[Contexto]_when[Acao]_then[Resultado]`, seguida por todos os demais arquivos de teste do branch (`RegisterUserUseCaseTest`, `RegisterControllerIT`). `AuthRegisterE2ETest` foge do padrão com nomes em português e sem a estrutura GWT: `cadastroComCorpoValidoRetorna201`, `cadastroDisparaTokenEEmailDeConfirmacao`, `cadastroComEmailDuplicadoRetorna409`, `cadastroComCorpoInvalidoRetorna400`.

**Solução:** renomear para o padrão do projeto, por exemplo:

```java
givenValidBody_whenRegister_thenReturns201WithUserFields()
givenValidBody_whenRegister_thenTokenAndConfirmationEmailDispatched()
givenDuplicateEmail_whenRegister_thenReturns409()
givenInvalidBody_whenRegister_thenReturns400WithInvalidFields()
```

---

### CR-05 — `.gitkeep` residual em pacotes já povoados 💡 SUGESTÃO

**Arquivos:** `application/usecases/.gitkeep`, `interfaces/controllers/.gitkeep`

Esses marcadores existiam para manter pacotes vazios versionados; agora que ambos os pacotes contêm classes reais (`RegisterUserUseCase`, `AuthController`), os `.gitkeep` são lixo. Remover ao commitar.

---

## Pontos positivos observados

- Separação de camadas correta: `RegisterUserUseCase` (application) depende apenas de interfaces de domínio (`UserRepository`, `UserTokenRepository`, `EmailGateway`) e do `PasswordEncoder` do Spring Security — nenhuma dependência de `infrastructure`/`controller`.
- Senha nunca trafega em texto puro para persistência (`passwordEncoder.encode` antes do `save`); testes de unidade e integração verificam explicitamente `doesNotContain("password123")` e o prefixo `{bcrypt}`.
- Resposta HTTP (`RegisterResponse`) não vaza `passwordHash`; testes de integração e E2E afirmam `$.password`/`$.passwordHash` ausentes.
- Bean Validation (`@NotBlank`, `@Email`, `@Size`) no `record RegisterRequest` reflete fielmente as Validation Rules do contrato (`name` 1–255, `email` válido ≤255, `password` 8–128).
- `AuthRegisterE2ETest` cobre integralmente as 4 acceptance criteria de SI-02.6, incluindo os cenários de erro (409/400) do spec plan.
- Uso de `@MockitoBean` (API não deprecated do Spring Boot 3.4+) e prefixo `UUID.randomUUID()` nos e-mails de teste, consistente com o padrão já estabelecido nos SIs anteriores.

---

## Round 2

Verificação do que foi aplicado do Round 1:

| CR | Status |
|---|---|
| CR-01 (race condition) | Aplicado — `try/catch DataIntegrityViolationException` em `RegisterUserUseCase.execute` + teste unitário `givenConcurrentRegistration_...`. Ver **CR-06** abaixo: a combinação com CR-02 anula esse catch no cenário real. |
| CR-02 (`@Transactional`) | Aplicado — anotação adicionada em `execute`. Ver **CR-06**. |
| CR-03 (duplicação de IT) | Aplicado — `RegisterControllerIT.java` removido; `AuthRegisterE2ETest` é o único suite de integração/E2E. |
| CR-04 (nomenclatura GWT) | Aplicado — métodos renomeados (`givenValidBody_whenRegister_thenReturns201WithUserFields`, etc.). |
| CR-05 (`.gitkeep`) | Aplicado — arquivos removidos. |

`./gradlew compileJava compileTestJava` continua passando sem erros.

---

### CR-06 — `@Transactional` (CR-02) neutraliza o `catch(DataIntegrityViolationException)` (CR-01) e pode disparar e-mail de confirmação para um cadastro que será revertido ⚠️ CRÍTICO

**Arquivo:** `RegisterUserUseCase.java:42-64`

As duas correções do Round 1 foram aplicadas corretamente em isolamento, mas a combinação das duas introduz uma regressão que nenhum teste do branch detecta.

```java
@Transactional
public User execute(String name, String email, String rawPassword) {
    ...
    try {
        savedUser = userRepository.save(user);          // (1) persist() — não faz INSERT ainda
    } catch (DataIntegrityViolationException ex) {
        throw new EmailAlreadyExistsException(...);      // nunca dispara no cenário real de corrida
    }
    ...
    userTokenRepository.save(confirmationToken);          // (2) persist() — também não faz INSERT ainda
    emailGateway.sendConfirmationEmail(...);               // (3) @Async — dispara imediatamente em outra thread
    return savedUser;
}                                                           // (4) proxy do @Transactional dá commit AQUI
```

`UserJpaEntity.id` usa `@GeneratedValue(strategy = GenerationType.UUID)` — o Hibernate 6 gera o UUID em memória, sem round-trip ao banco (é por isso que o `saveAndFlush()`/`EntityManager.refresh()` foram removidos no SI-02.2 Round 3). Isso significa que `jpaRepository.save(...)` (linhas 1 e 2) executa apenas `entityManager.persist(...)` e, com `FlushMode.AUTO` (padrão), o Hibernate **adia os `INSERT`s até o commit da transação**.

Antes do CR-02, cada chamada a `userRepository.save(...)` corria em sua própria transação (transação própria do método do Spring Data Repository), então o `INSERT` — e a violação de constraint, se houvesse — acontecia de forma síncrona, dentro do escopo do `try/catch`. Depois do CR-02, `execute()` inteiro roda em **uma única transação**; as chamadas do Spring Data Repository apenas participam dela (`Propagation.REQUIRED`). Consequência:

1. **O `catch` do CR-01 não pega a race condition real.** O `INSERT` do usuário só é enviado ao Postgres no commit, que acontece *depois* que `execute()` já retornou — fora do `try/catch`. O teste `givenConcurrentRegistration_...` só passa porque mocka `userRepository.save(...)` para lançar a exceção diretamente; ele não reproduz a ordem real de flush do JPA. Em produção, a violação de unique constraint na corrida ainda vaza como exceção não tratada na hora do commit.
2. **Pior: o e-mail de confirmação já foi disparado antes do commit.** Como o passo (3) roda antes do retorno do método (e o commit só acontece no retorno do proxy), num cadastro concorrente que perde a corrida, o usuário recebe um e-mail de confirmação apontando para um token cujo `INSERT` será revertido pelo rollback — link de confirmação para uma conta que não existe.

**Solução:** garantir que o `INSERT` do usuário aconteça de forma síncrona **antes** de criar o token e dispatchar o e-mail, para que (a) a constraint violation seja capturada onde o `try/catch` já está e (b) o e-mail só saia depois que sabemos que o usuário foi persistido. A forma mais simples, sem vazar `EntityManager` para o use case (mantendo a Regra da Dependência), é fazer o adapter flushar explicitamente nesse save:

```java
// UserRepositoryAdapter.java
@Override
public User save(User user) {
    return mapper.toDomain(jpaRepository.saveAndFlush(mapper.toJpa(user)));
}
```

Isso restaura o comportamento síncrono que existia antes do CR-02 especificamente para este `save`, sem reintroduzir o `EntityManager.refresh()` que foi removido no SI-02.2 (não é mais necessário — `@CreationTimestamp` já popula `createdAt` em memória). O restante do fluxo (`userTokenRepository.save` + `emailGateway.sendConfirmationEmail`) continua dentro da mesma transação, então uma falha ao salvar o token ainda reverte o usuário (mantém o ganho do CR-02).

Se preferirem não usar `saveAndFlush` no adapter (para não acoplar a interface de domínio a uma semântica de flush), a alternativa é remover o `try/catch` do use case e tratar `DataIntegrityViolationException` no `GlobalExceptionHandler` — mas isso sozinho **não resolve** o problema do e-mail prematuro; seria necessário também adiar `sendConfirmationEmail` para depois do commit (`TransactionSynchronizationManager.registerSynchronization(...afterCommit...)`), o que é mais código para o mesmo resultado. O `saveAndFlush` é a correção mais simples (KISS).

**Teste recomendado:** um teste de integração com duas requisições concorrentes reais (ex.: `ExecutorService` com 2 threads chamando `POST /api/auth/register` com o mesmo e-mail) asserindo exatamente um `201`, um `409`, e exatamente uma chamada a `emailGateway.sendConfirmationEmail`. O teste unitário atual não é suficiente porque mocka o ponto de falha em vez de exercitar o timing real do flush.

---

## Round 3

Verificação do que foi aplicado do Round 2:

| CR | Status |
|---|---|
| CR-06 (`@Transactional` + flush adiado) | Aplicado — `UserRepositoryAdapter.save()` agora usa `jpaRepository.saveAndFlush(...)`. Teste de concorrência real `givenConcurrentRegistration_whenSameEmail_thenExactlyOneSucceedsAndOneConflicts` adicionado em `AuthRegisterE2ETest` (2 threads + `CyclicBarrier` + `ExecutorService`). |

**Validação empírica** (não apenas leitura estática desta vez): rodei a suíte real com Testcontainers/OrbStack.

```
./gradlew test --tests "com.fcstreamtube.auth.AuthRegisterE2ETest" \
                --tests "com.fcstreamtube.application.usecases.RegisterUserUseCaseTest"
→ RegisterUserUseCaseTest:  4 testes, 0 falhas
→ AuthRegisterE2ETest:      5 testes, 0 falhas (inclui o teste de concorrência real)

./gradlew test  (suíte completa do backend)
→ 59 testes, 0 falhas, 0 erros
```

O teste de concorrência confirma exatamente o comportamento esperado: das duas requisições simultâneas com o mesmo e-mail, uma recebe `201` e a outra `409`; `emailGateway.sendConfirmationEmail` é chamado exatamente uma vez; e há exatamente uma linha em `users` para o e-mail usado. Isso fecha definitivamente o CR-06 — o `saveAndFlush` resolve tanto a captura da violação de constraint quanto o disparo prematuro do e-mail, porque agora o `INSERT` do usuário é sincronizado antes da criação do token e do envio do e-mail.

Não foram encontrados novos problemas de correção, arquitetura ou aderência às boas práticas nesta rodada. Um ponto residual, de escopo bem menor que o CR-06, fica registrado abaixo apenas como observação — não bloqueia o merge.

---

### CR-07 — Risco residual (bem menor): e-mail ainda pode disparar antes do commit final, se o `save` do token falhar após o `saveAndFlush` do usuário 💡 SUGESTÃO

**Arquivo:** `RegisterUserUseCase.java:57-64`

Com o `saveAndFlush` do CR-06, o cenário problemático original (e-mail duplicado) está coberto: a exceção ocorre e é traduzida antes de qualquer token ser criado ou e-mail disparado. Resta um cenário bem mais raro e não coberto por acceptance criteria: se `userTokenRepository.save(confirmationToken)` tiver sucesso, mas o **commit** da transação (que só acontece depois que `emailGateway.sendConfirmationEmail(...)` já foi chamado, na última linha do método) falhar por algum motivo tardio (ex.: perda de conexão entre o `flush` do token e o commit), o e-mail já terá sido disparado para um cadastro que será revertido.

Este é um risco pré-existente de qualquer código que dispare efeitos colaterais externos (e-mail, webhook, etc.) antes da confirmação de commit — não é uma regressão introduzida pelas correções deste review, é uma limitação estrutural residual e de probabilidade muito baixa (exige falha exatamente na janela entre o flush do token e o commit). Não estou classificando como bloqueante: tratar isso agora (ex.: `TransactionSynchronizationManager.registerSynchronization(...afterCommit...)` para o disparo do e-mail) seria adicionar complexidade para um cenário de borda que as acceptance criteria de SI-02.6 não exigem, e o próprio SI-02.5 já trata o envio como best-effort.

**Sugestão (opcional, não bloqueante):** se o time quiser fechar esse gap por completo em uma fase futura, mover o `emailGateway.sendConfirmationEmail(...)` para um listener `afterCommit` (ex.: publicar um evento de domínio `UserRegisteredEvent` e consumi-lo com `@TransactionalEventListener(phase = AFTER_COMMIT)`), em vez de chamar o gateway diretamente dentro do use case. Isso também prepara terreno para o `canal-aggregate` (slice irmão) reagir ao mesmo evento sem acoplar `RegisterUserUseCase` a ele.

---

## Conclusão do Round 3

SI-02.6 está aprovado nos critérios revisados (aderência ao spec, regras de negócio, boas práticas de Java/SOLID/Clean Architecture/KISS, guides do projeto). Todos os achados MAIOR/CRÍTICO dos Rounds 1 e 2 foram corrigidos e validados com testes reais (incluindo um teste de concorrência genuíno, não apenas mockado). O único ponto em aberto (CR-07) é uma sugestão de hardening futuro, não um bloqueio.

## Como proceder

1. Nenhuma ação obrigatória para fechar SI-02.6.
2. Opcional: avaliar CR-07 (event `afterCommit`) quando o `canal-aggregate` ou outro consumidor de eventos de registro entrar em cena.
3. Commitar SI-02.6.
