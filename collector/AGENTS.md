# AGENTS.md

Guidelines for developing this REST Spring Boot application.

## Tech Stack
- **Java:** 25
- **Framework:** Spring Boot 4.0
- **Build Tool:** Maven
- **Utilities:** Lombok
- **Testing:** JUnit 5 with Mockito (`MockitoExtension`)

## Coding Rules
- **Dependency Injection:** Always use constructor injection (e.g., `@RequiredArgsConstructor` with `private final` fields). Avoid field injection (`@Autowired` on fields).
- **Lombok:** Use Lombok annotations (`@Getter`, `@Setter`, `@RequiredArgsConstructor`, `@Builder`, etc.) to reduce boilerplate.
- **DTOs:** Define all DTOs as Java `record` classes.
- **Testing:** Write unit tests using JUnit 5 and `@ExtendWith(MockitoExtension.class)` after implementing each feature.

## Commands
- Build: `mvn clean compile`
- Test: `mvn test`
