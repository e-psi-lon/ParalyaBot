{
  description = "The official flake for ParalyaBot, the Discord bot of the Paralya server.";

  inputs.nixpkgs.url = "github:NixOS/nixpkgs/release-26.11";

  outputs =
    { self, nixpkgs }:
    let

      lib = nixpkgs.lib;
      systems = [
        "x86_64-linux"
        "aarch64-linux"
      ];

      baseGradleFileset = lib.fileset.unions [
        ./build-logic
        ./settings.gradle.kts
        ./gradle.properties
        ./gradle
        ./config
        ./build.gradle.kts
      ];

      modules = [
        "build-logic"
        "deps"
        "common"
        "bot"
        "lg"
        "sta"
        "ai"
      ];

      utils = import ./nix/parse-properties.nix {
        inherit lib;
        inherit (self) lastModifiedDate;
      };

      perSystem =
        system:
        let
          pkgs = nixpkgs.legacyPackages.${system};
          project-jdk = pkgs.jdk25;
          mkGradleBuild = import ./nix/gradle.nix {
            inherit
              lib
              baseGradleFileset
              modules
              project-jdk
              ;
            inherit (pkgs) stdenv gradle-packages;
            inherit (utils) parseProperties extractVersion;
          };
          headlessJdk = project-jdk.override {
            headless = true;
            enableGtk = false;
            enableJavaFX = false;
          };
          project-jre = pkgs.stdenv.mkDerivation {
            pname = "${headlessJdk.pname}-minimal-jre";
            version = headlessJdk.version;

            nativeBuildInputs = [ headlessJdk ];
            strictDeps = true;
            dontUnpack = true;
            dontInstall = true;
            stripDebugFlags = [ "--strip-unneeded" ];

            buildPhase = ''
              jlink --module-path ${headlessJdk}/lib/openjdk/jmods \
                --add-modules java.base,java.xml,java.naming,jdk.zipfs \
                --no-header-files --no-man-pages --strip-debug \
                --compress=zip-6 \
                --output $out
            '';
            inherit (headlessJdk) meta;
          };
          packages =
            let
              build-logic = pkgs.callPackage ./nix/pkgs/build-logic.nix { inherit mkGradleBuild; };
              deps = pkgs.callPackage ./nix/pkgs/deps.nix { inherit mkGradleBuild build-logic; };
              common = pkgs.callPackage ./nix/pkgs/common.nix {
                inherit mkGradleBuild build-logic;
                inherit (utils) extractVersion;
                inherit (deps) deps-compile deps-runtime;
              };
              paralyabot = pkgs.callPackage ./nix/pkgs/paralyabot.nix {
                inherit mkGradleBuild build-logic;
                inherit (deps) deps-compile;
                inherit (common) common-compile common-runtime;
              };
              paralyabot-image = pkgs.callPackage ./nix/pkgs/image.nix {
                inherit lib project-jre;
                inherit (paralyabot) paralyabot-jar;
                inherit (utils) lastCommitAsTimestamp;
              };
              lg-plugin = pkgs.callPackage ./nix/pkgs/plugins/lg.nix {
                inherit mkGradleBuild build-logic;
                inherit (deps) deps-compile;
                inherit (common) common-compile;
              };
              ai-plugin = pkgs.callPackage ./nix/pkgs/plugins/ai.nix {
                inherit mkGradleBuild build-logic;
                inherit (deps) deps-compile;
                inherit (common) common-compile;
              };
              cache = pkgs.callPackage ./nix/pkgs/cache.nix { inherit (utils) extractVersion; };
              paralyabot-cache-image = pkgs.callPackage ./nix/pkgs/cache-image.nix {
                paralyabot-cache = cache;
                inherit (utils) lastCommitAsTimestamp;
              };
            in
            {
              inherit
                build-logic
                project-jre
                paralyabot-image
                lg-plugin
                ai-plugin
                cache
                paralyabot-cache-image
                ;
              inherit (deps) deps-compile deps-runtime;
              inherit (common)
                common-compile
                common-runtime-deps
                common-runtime
                common-update
                ;
              inherit (paralyabot) paralyabot-jar paralyabot-jar-deps paralyabot-jar-update;

              build-logic-update = build-logic.mitmCache.updateScript;
              deps-compile-update = deps.deps-compile.mitmCache.updateScript;
              lg-plugin-update = lg-plugin.mitmCache.updateScript;
              ai-plugin-update = ai-plugin.mitmCache.updateScript;
            };

          devShells =
            let
              shells = pkgs.callPackage ./nix/shell {
                inherit lib project-jdk;
                inherit (utils) extractVersion;
              };
            in
            {
              inherit (shells)
                default
                ci-bot
                ci-bot-cache
                ci-plugin
                ;
            };
        in
        {
          inherit packages devShells;
        };
      outputsFor = lib.genAttrs systems perSystem;
    in
    {
      packages = lib.mapAttrs (_: o: o.packages) outputsFor;
      devShells = lib.mapAttrs (_: o: o.devShells) outputsFor;
    };
}
