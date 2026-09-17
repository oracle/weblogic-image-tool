---
title: "Prerequisites"
date: 2019-02-23T17:19:24-05:00
draft: false
weight: 1
description: "Learn about the Image Tool's prerequisites."
---

- A container image client on the build machine, such as Docker or Podman.
  - For Docker, use a maintained Engine and Buildx plugin. Buildx is used by default; the selected builder must support the requested platforms and output mode.
  - For Podman, a minimum version of 3.0.1 is required for single-platform builds. Multi-platform builds require 5.0 or later on both the client and server (when remote).
  - For cross-architecture builds, use the latest stable QEMU release supported by your build environment. See [version checks and multi-platform prerequisites]({{< relref "tools/multiplatform-build.md#checking-versions" >}}); newer versions do not guarantee that emulated installation or patching will complete.
- An installed version of Java to run Image Tool, version 11 or later. This does not change the JDK versions supported inside generated images; `--jdkVersion` still selects the image's JDK independently.
- Installers for Oracle WebLogic Server and Oracle JDK from the [Oracle Software Delivery Cloud](https://edelivery.oracle.com) for installation into the new image.
- When using the `imagetool` alias from `setup.sh` instead of the shell script (`imagetool.sh`), Bash version 4.0 or later is required for `<tab>` command completion.
- When using any of the patching options, `--patches`, `--recommendedPatches`, or `--latestPSU`, you will need to provide [Oracle Support](https://www.oracle.com/technical-resources/) credentials.

Image Tool uses the JDK HTTP client for Oracle Support requests and patch downloads. Existing proxy options
remain supported. The JDK disables Basic proxy authentication for HTTPS tunnels by default. If your proxy
requires it and your security policy permits it, set `JAVA_TOOL_OPTIONS=-Djdk.http.auth.tunneling.disabledSchemes=`
before starting Image Tool. Basic proxy authentication does not encrypt the credentials sent to the proxy.

Patch downloads have no overall time limit. Connection and response-header waits are limited to 30 seconds;
after headers arrive, a download can pause for up to five minutes without receiving data before it fails
and is retried. To adjust this stall limit, add `-Dimagetool.http.downloadIdleTimeoutSeconds=600` to
`JAVA_TOOL_OPTIONS`, for example. Use `0` to disable the download stall timeout. Failed attempts are
discarded and retried from the beginning; incomplete files are not published to the cache.

{{% notice note %}} The WebLogic Image Tool does not support a Stack Patch Bundle (SPB; see Doc ID [2764636.1](https://support.oracle.com/rs?type=doc&id=2764636.1)), because an SPB is _not_ a patch but a mechanism for applying all PSU and recommended CPU and SPU patches to a WebLogic Server installation, similar to invoking the Image Tool `create` or `update` command with the `--recommendedPatches` option.
{{% /notice %}}
