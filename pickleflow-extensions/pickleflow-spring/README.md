# PickleFlow Spring Integration (`pickleflow-spring`)

## Intent

Integrate Spring Framework (`ApplicationContext` / IoC) with PickleFlow's core APIs:

- `ObjectFactory` (`pickleflow-injection-api`) delegating bean resolution and scoped lifecycle to Spring.
- `ConfigurationSource` (`pickleflow-config-api`) backed by Spring `Environment` / property sources.
- `Converter` (`pickleflow-processor-api`) bridging Spring's `ConversionService`.
