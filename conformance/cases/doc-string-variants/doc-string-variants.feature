Feature: Doc string variants

  Scenario: A backtick doc string with a content type keeps only its content
    Given the text:
      ```json
      {"ok": true}
      ```
    Then the text is "{\"ok\": true}"

  Scenario: A doc string's indentation is removed up to its delimiter
    Given the text:
        """
          indented
        """
    Then the text is "  indented"
