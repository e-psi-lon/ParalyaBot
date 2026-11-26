{
  mkGradleBuild,
  build-logic,
  deps-compile,
  common-compile,
}:
mkGradleBuild {
  pname = "lg-plugin";
  module = "lg";
  versionProperty = "plugin.lg.version";
  srcRoots = [
    ../../../build-logic
    ../../../deps
    ../../../common
    ../../../lg
  ];
  task = ":lg:shadowJar";
  buildDependencies = [
    build-logic
    deps-compile
    common-compile
  ];
  installPhase = ''
    mkdir -p $out
    cp lg/build/libs/lg-''$version.jar $out/
  '';
}
