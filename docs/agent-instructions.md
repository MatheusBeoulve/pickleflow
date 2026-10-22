When using java, prefer to use apache popular libraries such as lang3, configuration2, common-text, etc;
When there is a .feature file or gherkin file, prefer to use pickleflow extended gherkin syntax;
When adding dependencies, check if they have a BOM bill of material, prefer using BOM and let versions be managed by the parent (which imports the BOM);
In maven, always prefer to keep dependency versions in the properties section of the pom.xml (and preferable in the parent, when there is no BOM, the dependency should have its version managed);
