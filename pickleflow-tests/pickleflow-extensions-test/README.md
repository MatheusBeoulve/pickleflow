# PickleFlow Extensions & Reporting Test Suite (`pickleflow-extensions-test`)

`pickleflow-extensions-test` verifies multi-extension integration including SpEL expressions, attachments, data conversions (JSON, XML, SQL), and multi-format reports.

---

## What Is Covered

- **`AttachmentAndExpressionFeatureExecutionTest`**: SpEL dynamic expression evaluation (`#{@bean.method(...)}`, Elvis, ternary), property placeholders (`${...}`), and step attachment creation/retrieval.
- **`EndToEndReportsAndAttachmentsIntegrationTest`**: E2E execution generating attachments, HTML/JSON report emission, IDE feedback events, and artifact serialization.
