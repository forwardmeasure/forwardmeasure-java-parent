# forwardmeasure-java-parent

Public Apache-2.0 Maven parent, plugin versions, third-party BOMs, framework parents (`neutral`, `quarkus`, `spring`, `micronaut`), and build policy plugin (`forwardmeasure-java-policy-maven-plugin`) shared by all ForwardMeasure Java repositories.

Contains **zero** proprietary code, internal product BOMs, or private artifact references.

## Coordinates

- Parent: `com.forwardmeasure.build:forwardmeasure-java-parent:1.1.0`
- Framework parents: `com.forwardmeasure.build:forwardmeasure-java-{neutral,quarkus,spring,micronaut}-parent:1.1.0`
- Third-party BOMs: `com.forwardmeasure.build:forwardmeasure-java-{libraries,quarkus,spring,micronaut,spark}-bom:1.1.0`
- Policy plugin: `com.forwardmeasure.build:forwardmeasure-java-policy-maven-plugin:1.1.0`

## First-time build (empty local Maven repository)

```bash
mvn -N -Dplatform.policy.bootstrap=true install
mvn -pl forwardmeasure-java-policy-maven-plugin -Dplatform.policy.bootstrap=true install
mvn clean install
```

## Public releases

Source and javadoc jars are attached with `-Prelease`. Signing and Maven Central publishing credentials must be configured externally in `~/.m2/settings.xml` or CI secrets and are never committed to this repository.
