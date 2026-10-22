# PickleFlow Spring Boot Test Suite (`pickleflow-spring-boot-test`)

`pickleflow-spring-boot-test` is an internal integration test module validating that PickleFlow operates seamlessly inside an authentic Spring Boot 3 environment.

### Capabilities Tested
- **`@SpringBootTest`**: Bootstrap of a full Spring Boot application context (`@SpringBootApplication`).
- **`@MockBean` Integration**: Mockito `@MockBean` replacements injected and resolved into `@Glue` step definitions.
- **`@ScenarioScope`**: Verification that custom scenario-scoped beans are isolated per scenario under a Spring Boot managed context.
- **Both Test Engines**: End-to-end execution through `PickleFlowRunner` and native JUnit 5 dynamic tests (`PickleFlowJUnit`).

### Build & Execution
```bash
./mvnw test -pl pickleflow-tests/pickleflow-spring-boot-test -o
```
