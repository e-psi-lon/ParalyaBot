{
  callPackage,
  mkShell,
  mkShellNoCC,
  go,
  curl,
  skopeo,
  golangci-lint,
  project-jdk,
  extractVersion,
  ...
}:
let
  tools = callPackage ./tools.nix { };
  inherit (callPackage ./components.nix { }) components order;
  pbot = callPackage ./pbot.nix { inherit components order tools; };

  rootHook = ''
     PROJECT_ROOT=$(git rev-parse --show-toplevel 2>/dev/null || pwd)
     export PROJECT_ROOT
   '';

  mkCiShell =
    {
      version,
      publish,
    }:
    mkShellNoCC {
      packages = [ publish skopeo ];
      shellHook = rootHook + ''
        export PUBLISH_VERSION="${version}"
      '';
    };
in
{
  default = mkShell {
    packages = [
      pbot
      project-jdk
      go
      golangci-lint
    ];
    shellHook = rootHook + ''
      ln -sfn ${project-jdk}/lib/openjdk $PROJECT_ROOT/.jdk
      ln -sfn ${go} $PROJECT_ROOT/.goroot
      export JAVA_HOME=$PROJECT_ROOT/.jdk
      export PARALYABOT_VERSION=${extractVersion "paralyabot.version"}
      export PARALYABOT_CACHE_VERSION=${extractVersion "paralyabot.cache.version"}
    '';
  };

  ci-bot = mkCiShell {
    version = extractVersion "paralyabot.version";
    publish = components.bot.publish;
  };

  ci-bot-cache = mkCiShell {
    version = extractVersion "paralyabot.cache.version";
    publish = components.cache.publish;
  };
  ci-plugin = mkShellNoCC {
    packages = [ tools.build-plugin curl ];
    shellHook = rootHook;
  };
}
