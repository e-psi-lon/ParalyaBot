{ lib, writeShellScriptBin, writeShellApplication, skopeo, gzip }:
let
  inherit (import ./common.nix) requireRoot;
  network = "paralya-bot-network";
  cacheContainer = "ParalyaBotCache";

  detectRuntime = ''
    if command -v docker &> /dev/null; then
        RUNTIME=docker
    elif command -v podman &> /dev/null; then
        RUNTIME=podman
    else
        echo "Neither docker nor podman found" >&2
        exit 1
    fi
  '';
  prepareBuild = c: ''
      ${requireRoot}
      IMAGE_PATH=$(nix build "$PROJECT_ROOT#${c.imageAttr}" --print-out-paths --show-trace)
  '';

  definitions = {
    cache = {
      name = "bot-cache";
      imageAttr = "paralyabot-cache-image";
      image = "paralyabot-cache";
      container = cacheContainer;
      runArgs = [ ];
    };
    bot = {
      name = "bot";
      imageAttr = "paralyabot-image";
      image = "paralyabot";
      container = "ParalyaBot";
      runArgs = [
        ''--env KORD_CACHE_URL="redis://${cacheContainer}:6379"''
        ''--volume "$PROJECT_ROOT/container:/app/external:Z"''
      ];
    };
  };

  mkComponent =
    c:
    let
      publish = writeShellApplication {
        name = "publish-${c.name}";
        runtimeInputs = [ skopeo gzip ];
        text = ''
          ${prepareBuild c}
          echo "Publishing ${c.name} image..."
          if [ -z "''${PUBLISH_VERSION:-}" ]; then
              echo "PUBLISH_VERSION must be set to publish an image." >&2
              exit 1
          fi
          if [ -z "''${FORGEJO_SERVER_URL:-}" ] || [ -z "''${FORGEJO_ACTOR:-}" ] || \
             [ -z "''${REGISTRY_TOKEN:-}" ] || [ -z "''${FORGEJO_REPOSITORY_OWNER:-}" ]; then
              echo "Forgejo registry credentials and repository details must be set." >&2
              exit 1
          fi
          HOST="''${FORGEJO_SERVER_URL#http://}"
          HOST="''${HOST#https://}"
          HOST="''${HOST%/}"

          ref="docker://$HOST/$FORGEJO_REPOSITORY_OWNER/${c.image}"
          creds="$FORGEJO_ACTOR:$REGISTRY_TOKEN"

          "$IMAGE_PATH" | gzip --fast | skopeo copy \
            --dest-creds "$creds" \
            --insecure-policy \
            docker-archive:/dev/stdin "$ref:$PUBLISH_VERSION"

          skopeo copy --src-creds "$creds" --dest-creds "$creds" \
            --insecure-policy \
            "$ref:$PUBLISH_VERSION" "$ref:latest"
        '';
      };

      build = writeShellApplication {
        name = "build-${c.name}";
        text = ''
          ${prepareBuild c}
          ${detectRuntime}
          echo "Loading ${c.name} image into $RUNTIME..."
          "$IMAGE_PATH" | "$RUNTIME" load
        '';
      };

      run = writeShellScriptBin "run-${c.name}" ''
        set -e
        ${requireRoot}
        CONTAINER_NAME="''${1:-${c.container}}"
        echo "Starting container: $CONTAINER_NAME..."
        podman network exists ${network} || podman network create ${network}
        podman run \
            --name "$CONTAINER_NAME" \
            --replace \
            --detach \
            --network ${network} \
            --userns=keep-id \
        ${lib.concatMapStrings (a: "    ${a} \\\n") c.runArgs}    localhost/${c.image}:latest
        echo "Container $CONTAINER_NAME started successfully."
      '';

      up = writeShellScriptBin "up-${c.name}" ''
        ${lib.getExe build} && ${lib.getExe run} "$@"
      '';
    in
    {
      inherit publish build run up;
    };
in
{
  components = lib.mapAttrs (_: mkComponent) definitions;
  # Start order for "all": the cache must be up before the bot.
  order = [
    "cache"
    "bot"
  ];
}
