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

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginExecution;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.util.xml.Xpp3Dom;

/**
 * Says, before anything is built, what a build run selected and what it expects of this module:
 * whether it builds an image and, if so, the resolved repository and tag, whether a build and a
 * push are bound, and whether this run means to publish. Every selected module writes one record,
 * an image module or not, and the first to run also writes the list of all selected modules. The
 * build can then tell a selection that builds no image from one whose records are missing, notices
 * an image that was selected but never built, and never records an image outside the selection. A
 * module restored from the Maven build cache still writes its record, because its image is still
 * built and pushed.
 */
@Mojo(name = "image-expectation", defaultPhase = LifecyclePhase.VALIDATE, threadSafe = true)
public final class ImageExpectationMojo extends AbstractMojo {
  static final String DOCKER_PLUGIN = "io.fabric8:docker-maven-plugin";
  static final String POLICY_PLUGIN =
      "com.forwardmeasure.build:forwardmeasure-java-policy-maven-plugin";

  /** The build run's directory; without one (a Maven run outside build.sh) nothing is written. */
  @Parameter(property = "image.release.run")
  File runDirectory;

  @Parameter(property = "container-image.push", defaultValue = "false")
  boolean publish;

  @Parameter(defaultValue = "${project}", readonly = true, required = true)
  MavenProject project;

  /** Every module Maven selected for this run. */
  @Parameter(defaultValue = "${reactorProjects}", readonly = true, required = true)
  List<MavenProject> reactorProjects;

  @Override
  public void execute() throws MojoExecutionException, MojoFailureException {
    if (runDirectory == null) return;
    String module = id(project);
    String reference = imageReference(project);
    boolean pushBound = reference != null && goals(project).contains("push");
    String record =
        "{\n"
            + "  \"module\": "
            + quote(module)
            + ",\n"
            + "  \"reference\": "
            + (reference == null ? "null" : quote(reference))
            + ",\n"
            + "  \"pushBound\": "
            + pushBound
            + ",\n"
            + "  \"publish\": "
            + publish
            + "\n"
            + "}\n";
    try {
      Path run = Files.createDirectories(runDirectory.toPath());
      writeSelectionOnce(run);
      Path expected = Files.createDirectories(run.resolve("expected"));
      String name = project.getGroupId() + "__" + project.getArtifactId() + ".json";
      Path partial = Files.createTempFile(expected, name, ".partial");
      Files.writeString(partial, record, StandardCharsets.UTF_8);
      Files.move(
          partial,
          expected.resolve(name),
          StandardCopyOption.ATOMIC_MOVE,
          StandardCopyOption.REPLACE_EXISTING);
    } catch (IOException failure) {
      throw new MojoExecutionException(
          "Cannot record what " + module + " builds in " + runDirectory, failure);
    }
  }

  /** The one image this module builds, or null when no docker build goal is bound. */
  private static String imageReference(MavenProject project) throws MojoFailureException {
    String module = id(project);
    Plugin docker =
        project.getBuild() == null ? null : project.getBuild().getPluginsAsMap().get(DOCKER_PLUGIN);
    if (docker == null) return null;
    Set<String> references = new LinkedHashSet<>();
    for (PluginExecution execution : docker.getExecutions())
      if (execution.getGoals().contains("build"))
        references.addAll(imageNames(execution.getConfiguration(), docker.getConfiguration()));
    if (references.isEmpty()) {
      if (goals(project).contains("build"))
        throw new MojoFailureException(module + " has a Docker build with no image name");
      return null;
    }
    if (references.size() != 1)
      throw new MojoFailureException(
          module
              + " builds "
              + references.size()
              + " images ("
              + references
              + "); a module builds one image");
    String reference = references.iterator().next();
    if (reference.contains("${"))
      throw new MojoFailureException(
          module + ": the image name " + reference + " has an unresolved property");
    return reference;
  }

  private static Set<String> goals(MavenProject project) {
    Set<String> goals = new LinkedHashSet<>();
    Plugin docker =
        project.getBuild() == null ? null : project.getBuild().getPluginsAsMap().get(DOCKER_PLUGIN);
    if (docker != null)
      docker.getExecutions().forEach(execution -> goals.addAll(execution.getGoals()));
    return goals;
  }

  /**
   * selection.json: every selected module and whether it runs this goal, so a missing record is
   * told apart from a module that never writes one. Modules run in parallel; the first link wins
   * and the others find the file there.
   */
  private void writeSelectionOnce(Path run) throws IOException, MojoFailureException {
    Path selection = run.resolve("selection.json");
    if (Files.exists(selection)) return;
    StringBuilder text = new StringBuilder("{\n  \"modules\": [");
    String separator = "\n";
    for (MavenProject selected : reactorProjects) {
      // Recovery still needs the tag if Maven stops or a per-module record disappears.
      String reference = imageReference(selected);
      boolean reporting = reports(selected);
      if (reference != null && !reporting)
        throw new MojoFailureException(id(selected) + " builds an image without image-expectation");
      text.append(separator)
          .append("    {\"module\": ")
          .append(quote(id(selected)))
          .append(", \"reports\": ")
          .append(reporting)
          .append(", \"reference\": ")
          .append(reference == null ? "null" : quote(reference))
          .append("}");
      separator = ",\n";
    }
    text.append("\n  ]\n}\n");
    Path partial = Files.createTempFile(run, "selection", ".partial");
    try {
      Files.writeString(partial, text, StandardCharsets.UTF_8);
      Files.createLink(selection, partial);
    } catch (FileAlreadyExistsException alreadyWritten) {
      // Another module of this run wrote it first.
    } finally {
      Files.deleteIfExists(partial);
    }
  }

  /** Whether a module's effective build runs this goal. */
  static boolean reports(MavenProject selected) {
    Plugin policy =
        selected.getBuild() == null
            ? null
            : selected.getBuild().getPluginsAsMap().get(POLICY_PLUGIN);
    return policy != null
        && policy.getExecutions().stream()
            .anyMatch(execution -> execution.getGoals().contains("image-expectation"));
  }

  private static String id(MavenProject project) {
    return project.getGroupId() + ":" + project.getArtifactId();
  }

  /** The image names of one build execution; its own configuration wins over the plugin's. */
  static List<String> imageNames(Object execution, Object plugin) {
    List<String> names = names(execution);
    return names.isEmpty() ? names(plugin) : names;
  }

  private static List<String> names(Object configuration) {
    List<String> names = new ArrayList<>();
    if (!(configuration instanceof Xpp3Dom dom)) return names;
    Xpp3Dom images = dom.getChild("images");
    if (images == null) return names;
    for (Xpp3Dom image : images.getChildren("image")) {
      Xpp3Dom name = image.getChild("name");
      if (name != null && name.getValue() != null && !name.getValue().isBlank())
        names.add(name.getValue().trim());
    }
    return names;
  }

  static String quote(String value) {
    StringBuilder quoted = new StringBuilder("\"");
    for (char character : value.toCharArray()) {
      if (character == '"' || character == '\\') quoted.append('\\').append(character);
      else if (character < 0x20) quoted.append(String.format("\\u%04x", (int) character));
      else quoted.append(character);
    }
    return quoted.append('"').toString();
  }
}
