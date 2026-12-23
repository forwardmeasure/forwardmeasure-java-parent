/*
 * Licensed to the Apache Software Foundation (ASF) under one or more contributor license
 * agreements. See the NOTICE file distributed with this work for additional information regarding
 * copyright ownership. The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with the License. You may obtain a
 * copy of the License at https://www.apache.org/licenses/LICENSE-2.0 Unless required by applicable
 * law or agreed to in writing, software distributed under the License is distributed on an "AS IS"
 * BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the License
 * for the specific language governing permissions and limitations under the License.
 */
package com.forwardmeasure.build.policy;

import java.util.ArrayList;
import java.util.List;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginExecution;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.util.xml.Xpp3Dom;

/** Rejects local declarations that override the inherited ForwardMeasure platform. */
@Mojo(name = "check", defaultPhase = LifecyclePhase.VALIDATE, threadSafe = true)
public final class CheckPolicyMojo extends AbstractMojo {
  @Parameter(defaultValue = "${project}", readonly = true, required = true)
  MavenProject project;

  /** Explicit local exceptions, also checked against the original POM by PolicyInspector. */
  @Parameter List<VersionOverride> overrides;

  public static final class VersionOverride {
    public String key;
    public String reason;
  }

  @Override
  public void execute() throws MojoFailureException {
    // An authority POM itself necessarily declares all owned versions.
    if (isAuthority(project)) return;
    List<MavenProject> authorities = new ArrayList<>();
    for (MavenProject ancestor = project.getParent();
        ancestor != null;
        ancestor = ancestor.getParent()) {
      if (isAuthority(ancestor)) authorities.add(ancestor);
    }
    if (authorities.isEmpty())
      throw new MojoFailureException("ForwardMeasure Java parent or platform ancestor is missing");
    // Merge from outermost ancestor inward so platform overlays extend java-parent.
    PlatformPolicy policy =
        PlatformPolicy.from(authorities.get(authorities.size() - 1).getOriginalModel());
    for (int i = authorities.size() - 2; i >= 0; i--) {
      policy =
          PlatformPolicy.merge(policy, PlatformPolicy.from(authorities.get(i).getOriginalModel()));
    }
    List<String> violations =
        new ArrayList<>(
            new PolicyInspector(policy, project.getGroupId()).inspect(project.getOriginalModel()));
    if (packagesQuarkusApplication(project) && !jarOmitsMavenDescriptor(project))
      violations.add(
          "runs quarkus:build with the Maven descriptor in its jar, so the application is packaged"
              + " differently when the build cache restores the jar; inherit a Quarkus parent that"
              + " sets container-image.jar.maven-descriptor to false");
    if (!violations.isEmpty()) {
      throw new MojoFailureException(
          "ForwardMeasure Java platform policy violations in "
              + project.getGroupId()
              + ":"
              + project.getArtifactId()
              + ":\n - "
              + String.join("\n - ", violations));
    }
    getLog().debug("ForwardMeasure Java platform policy passed");
  }

  private static boolean isAuthority(MavenProject candidate) {
    return ("com.forwardmeasure.platform".equals(candidate.getGroupId())
            && "forwardmeasure-platform".equals(candidate.getArtifactId()))
        || ("com.forwardmeasure.core".equals(candidate.getGroupId())
            && ("forwardmeasure-java-core".equals(candidate.getArtifactId())
                || "forwardmeasure-java-core-bom".equals(candidate.getArtifactId())))
        || ("com.forwardmeasure.build".equals(candidate.getGroupId())
            && "forwardmeasure-java-parent".equals(candidate.getArtifactId()));
  }

  /** Whether the effective build runs quarkus-maven-plugin's build goal. */
  static boolean packagesQuarkusApplication(MavenProject project) {
    return project.getBuildPlugins().stream()
        .filter(plugin -> "quarkus-maven-plugin".equals(plugin.getArtifactId()))
        .flatMap(plugin -> plugin.getExecutions().stream())
        .anyMatch(execution -> execution.getGoals().contains("build"));
  }

  /**
   * Whether the main jar leaves META-INF/maven out: the setting of maven-jar-plugin's default-jar
   * execution, which is what Maven configures the goal with, and the plugin's own setting where
   * that execution has none. Quarkus packages the application from target/classes when the jar is
   * built in the same run and from the jar when the build cache restored it; the descriptor is the
   * content the two do not share. Other jar executions build classifier jars that Quarkus does not
   * package, so they are not read.
   */
  static boolean jarOmitsMavenDescriptor(MavenProject project) {
    Plugin jar = project.getPlugin("org.apache.maven.plugins:maven-jar-plugin");
    if (jar == null) return false;
    PluginExecution main = jar.getExecutionsAsMap().get("default-jar");
    String setting = main == null ? null : addMavenDescriptor(main.getConfiguration());
    if (setting == null) setting = addMavenDescriptor(jar.getConfiguration());
    return "false".equals(setting);
  }

  private static String addMavenDescriptor(Object configuration) {
    if (!(configuration instanceof Xpp3Dom dom)) return null;
    Xpp3Dom archive = dom.getChild("archive");
    Xpp3Dom descriptor = archive == null ? null : archive.getChild("addMavenDescriptor");
    return descriptor == null || descriptor.getValue() == null
        ? null
        : descriptor.getValue().trim();
  }
}
