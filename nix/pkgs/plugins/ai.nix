{
  mkGradleBuild,
  build-logic,
  deps-compile,
  common-compile,
}:
mkGradleBuild {
  pname = "ai-plugin";
  module = "ai";
  versionProperty = "plugin.ai.version";
  srcRoots = [
    ../../../build-logic
    ../../../deps
    ../../../common
    ../../../ai
  ];
  task = ":ai:shadowJar";
  buildDependencies = [
    build-logic
    deps-compile
    common-compile
  ];
  installPhase = ''
    mkdir -p $out
    cp ai/build/libs/ai-''$version.jar $out/
  '';
}
