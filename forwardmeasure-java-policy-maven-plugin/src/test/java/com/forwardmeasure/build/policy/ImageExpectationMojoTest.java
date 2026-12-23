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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.apache.maven.model.Build;
import org.apache.maven.model.Model;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginExecution;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ImageExpectationMojoTest {
  @TempDir Path directory;

  @Test
  void recordsTheResolvedImageAndWhetherThisRunPublishesIt() throws Exception {
    var mojo = module("docker.io/forwardmeasure/example:1.1.0", true, true);
    mojo.publish = true;
    mojo.execute();
    String record = Files.readString(directory.resolve("expected/com.example__example-image.json"));
    assertTrue(record.contains("\"module\": \"com.example:example-image\""), record);
    assertTrue(
        record.contains("\"reference\": \"docker.io/forwardmeasure/example:1.1.0\""), record);
    assertTrue(record.contains("\"pushBound\": true"), record);
    assertTrue(record.contains("\"publish\": true"), record);
    try (var files = Files.list(directory.resolve("expected"))) {
      assertEquals(1, files.count());
    }
  }

  @Test
  void aModuleWithoutAPushGoalIsRecordedAsSuchSoThatAPublishingRunCanRefuseIt() throws Exception {
    var mojo = module("docker.io/forwardmeasure/example:1.1.0", true, false);
    mojo.publish = true;
    mojo.execute();
    String record = Files.readString(directory.resolve("expected/com.example__example-image.json"));
    assertTrue(record.contains("\"pushBound\": false"), record);
  }

  @Test
  void aBuildThatDoesNotPublishSaysSo() throws Exception {
    var mojo = module("docker.io/forwardmeasure/example:1.1.0", true, true);
    mojo.execute();
    String record = Files.readString(directory.resolve("expected/com.example__example-image.json"));
    assertTrue(record.contains("\"publish\": false"), record);
  }

  @Test
  void aModuleWithoutABoundImageBuildSaysItBuildsNone() throws Exception {
    var mojo = module("docker.io/forwardmeasure/example:1.1.0", false, false);
    mojo.execute();
    String record = Files.readString(directory.resolve("expected/com.example__example-image.json"));
    assertTrue(record.contains("\"reference\": null"), record);
    assertTrue(record.contains("\"pushBound\": false"), record);
    Files.delete(directory.resolve("expected/com.example__example-image.json"));
    mojo = module("docker.io/forwardmeasure/example:1.1.0", true, true);
    mojo.project.getBuild().getPlugins().clear();
    mojo.execute();
    record = Files.readString(directory.resolve("expected/com.example__example-image.json"));
    assertTrue(record.contains("\"reference\": null"), record);
  }

  @Test
  void aRunWithoutARunDirectoryWritesNothing() throws Exception {
    var mojo = module("docker.io/forwardmeasure/example:1.1.0", true, true);
    mojo.runDirectory = null;
    mojo.execute();
    try (var files = Files.list(directory)) {
      assertEquals(0, files.count());
    }
  }

  @Test
  void theFirstModuleListsEverySelectedModuleAndWhetherItReports() throws Exception {
    var mojo = module("docker.io/forwardmeasure/example:1.1.0", true, true);
    var silent = new Model();
    silent.setGroupId("com.example");
    silent.setArtifactId("no-platform-parent");
    silent.setVersion("1");
    var reporting = new Model();
    reporting.setGroupId("com.example");
    reporting.setArtifactId("library");
    reporting.setVersion("1");
    reporting.setBuild(new Build());
    reporting.getBuild().addPlugin(policyPlugin());
    mojo.reactorProjects =
        List.of(mojo.project, new MavenProject(silent), new MavenProject(reporting));
    mojo.execute();
    String selection = Files.readString(directory.resolve("selection.json"));
    assertTrue(
        selection.contains(
            "{\"module\": \"com.example:example-image\", \"reports\": true, "
                + "\"reference\": \"docker.io/forwardmeasure/example:1.1.0\"}"),
        selection);
    assertTrue(
        selection.contains(
            "{\"module\": \"com.example:no-platform-parent\", \"reports\": false, \"reference\":"
                + " null}"),
        selection);
    assertTrue(
        selection.contains(
            "{\"module\": \"com.example:library\", \"reports\": true, \"reference\": null}"),
        selection);
    // A later module of the same run leaves the list as the first one wrote it.
    var later = module("docker.io/forwardmeasure/example:1.1.0", true, true);
    later.reactorProjects = List.of(later.project);
    later.execute();
    assertEquals(selection, Files.readString(directory.resolve("selection.json")));
    try (var files = Files.list(directory)) {
      assertEquals(2, files.count());
    }
  }

  @Test
  void theFirstModuleRejectsAnImageWhoseGoalWillNeverReport() {
    var first = module("unused", false, false);
    var other = module("docker.io/forwardmeasure/other:1.1.0", true, true);
    other
        .project
        .getBuild()
        .getPlugins()
        .removeIf(plugin -> plugin.getArtifactId().endsWith("policy-maven-plugin"));
    first.reactorProjects = List.of(first.project, other.project);
    assertThrows(MojoFailureException.class, first::execute);
  }

  @Test
  void aDockerBuildWithoutAnImageNameIsNotALibrary() {
    var mojo = module("", true, true);
    assertThrows(MojoFailureException.class, mojo::execute);
  }

  @Test
  void anUnresolvedImageNameFailsTheBuild() throws Exception {
    var mojo = module("docker.io/forwardmeasure/${missing}:1.1.0", true, true);
    assertThrows(MojoFailureException.class, mojo::execute);
  }

  /** A module whose docker plugin has a goal-less inherited execution, as every producer has. */
  private ImageExpectationMojo module(String name, boolean buildBound, boolean pushBound) {
    var plugin = new Plugin();
    plugin.setGroupId("io.fabric8");
    plugin.setArtifactId("docker-maven-plugin");
    var configuration = new Xpp3Dom("configuration");
    var images = new Xpp3Dom("images");
    var image = new Xpp3Dom("image");
    var imageName = new Xpp3Dom("name");
    imageName.setValue(name);
    image.addChild(imageName);
    images.addChild(image);
    configuration.addChild(images);
    plugin.setConfiguration(configuration);
    var inherited = new PluginExecution();
    inherited.setId("build-keycloak-image");
    inherited.setConfiguration(configuration);
    plugin.addExecution(inherited);
    if (buildBound) plugin.addExecution(execution("build-container-image", "build", configuration));
    if (pushBound) plugin.addExecution(execution("push-container-image", "push", configuration));
    var build = new Build();
    build.addPlugin(plugin);
    build.addPlugin(policyPlugin());
    var model = new Model();
    model.setGroupId("com.example");
    model.setArtifactId("example-image");
    model.setVersion("1.1.0");
    model.setBuild(build);
    var mojo = new ImageExpectationMojo();
    mojo.project = new MavenProject(model);
    mojo.reactorProjects = List.of(mojo.project);
    mojo.runDirectory = directory.toFile();
    return mojo;
  }

  private static Plugin policyPlugin() {
    var execution = new PluginExecution();
    execution.setId("image-expectation");
    execution.setGoals(List.of("image-expectation"));
    var plugin = new Plugin();
    plugin.setGroupId("com.forwardmeasure.build");
    plugin.setArtifactId("forwardmeasure-java-policy-maven-plugin");
    plugin.addExecution(execution);
    return plugin;
  }

  private static PluginExecution execution(String id, String goal, Xpp3Dom configuration) {
    var execution = new PluginExecution();
    execution.setId(id);
    execution.setPhase("package");
    execution.setGoals(List.of(goal));
    execution.setConfiguration(configuration);
    return execution;
  }
}
