# extended: true
Feature: Environment Specific Verification

  @Env("prod")
  Scenario: Production deployment check
    When the deployment verification runs

  @Env("dev")
  Scenario: Development deployment check
    When the deployment verification runs
