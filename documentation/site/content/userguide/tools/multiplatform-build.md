---
title: "Cross-Platform and Multi-Platforms Build"
date: 2025-01-11
draft: false
weight: 1
description: "Experimental Support for building cross-platform and multi-platforms images."
---

Image Tool can build `linux/amd64` and `linux/arm64` images from one host using emulation for the
non-native architecture. Docker uses Buildx; Podman 5.0 or later uses its native multi-platform build
and manifest support. Image Tool does not create or configure builders or install emulators automatically.

**Known limitation:** Cross-architecture emulation can intermittently hang during middleware
installation or OPatch operations, including patch application. Treat this as a general emulation
limitation, not one restricted to a particular middleware, JDK, or OPatch version. It can affect
Docker and Podman, in either architecture direction, including patching an existing image.
An unpatched build or a previous successful patched build does not guarantee that a later run will complete.
The root cause remains unconfirmed; the existing Java process-launch option is not a confirmed fix.
If affected, build and patch on native builders matching each target architecture, then publish the
images together in a multi-platform manifest.

Image Tool emits conditional guidance for builds that install middleware or perform OPatch operations,
including dry runs. This warning does not mean emulation was detected: the selected builder may run
remotely or use multiple native nodes.

## Prerequisite:

Use the latest stable QEMU release supported by your build environment or emulator provider.
Verify the emulator actually used by the build worker: updating Docker, Podman, or the VM manager,
or downloading a newer emulator helper image, may not replace an existing `binfmt_misc` registration.
Follow your provider's update procedure only when no affected builds or workloads are running.
A newer emulator is recommended, not a guarantee against installation or OPatch hangs; the warning above still applies.
See [QEMU downloads](https://www.qemu.org/download/) and your emulator provider's documentation.

Docker requires the Buildx plugin and a builder supporting the requested platforms. Check with
`docker buildx inspect --bootstrap`. A `docker-container` builder can be configured separately if needed.
Single-platform Docker builds use Buildx and `--load` by default; `--useBuildx=false` retains plain
`docker build` for one platform. Multiple Docker platforms always select Buildx.

For multiple Docker platforms, explicitly choose `--push`, `--load`, or a build exporter such as
`-- --output=type=oci,dest=image.tar`. Multi-platform `--load` requires a compatible builder and a
containerd-backed Docker image store; the classic Docker image store cannot load a manifest list.
Nothing is pushed implicitly. See [Docker multi-platform builds](https://docs.docker.com/build/building/multi-platform/).

For multi-platform Podman builds, Image Tool requires Podman 5.0+ on both the client and server
(when remote). This is the supported baseline, not a claim that the feature first appeared in 5.0.
Podman builds all requested platforms with `podman build --platform ... --manifest <temporary-name>`.
After a successful build, Image Tool assigns the requested tag to the new manifest and removes its
temporary name. Rebuilding a tag replaces its manifest instead of accumulating entries from previous builds;
a failed build leaves the previous tagged result intact. `--load` is unnecessary with Podman.
When `--push` is requested, a successful
multi-platform build is followed by `podman manifest push --all <tag>`; single-platform results use
`podman push <tag>`. There is no Image Tool loop creating per-platform tags or assembling manifests.
See [Podman build](https://docs.podman.io/en/v5.0.0/markdown/podman-build.1.html).

Do not combine `--push` and `--load`. Registry publishing requires an appropriate image tag and login.
`--dryRun --skipcleanup` prints the build/publish commands and retains the context without executing them;
the Podman version check runs only for an actual multi-platform build.

### Checking versions

Use maintained Docker, Buildx, and Podman releases supported by your environment. Image Tool enforces
Podman 5.0+ for multi-platform builds, but does not enforce a numeric Docker, Buildx, or QEMU minimum.
No QEMU minimum has been established that guarantees freedom from installation or OPatch hangs.

For Docker, check both the client and server, the Buildx plugin, and the selected builder:

```bash
docker version
docker buildx version
docker buildx ls
docker buildx inspect --bootstrap
```

`docker --version` alone reports only the client. Inspect each builder node's endpoint, BuildKit version,
and supported platforms; `--bootstrap` can start the builder. Use the same context and builder as the
Image Tool command, including any `DOCKER_CONTEXT` or `BUILDX_BUILDER` setting.
See [Docker version](https://docs.docker.com/reference/cli/docker/version/) and
[Buildx inspect](https://docs.docker.com/reference/cli/docker/buildx/inspect/).

For Podman, check the client and, for remote connections, the server:

```bash
podman version
podman version --format '{{.Client.Version}} {{if .Server}}{{.Server.Version}}{{end}}'
```

Both reported versions must be 5.0 or later for multi-platform builds. Use the same connection and
rootless or rootful invocation as the build. See [Podman version](https://docs.podman.io/en/latest/markdown/podman-version.1.html).

If using the `tonistiigi/binfmt` helper, check the QEMU version bundled in the helper image:

```bash
docker run --rm --pull=always docker.io/tonistiigi/binfmt:latest --version
# Podman alternative:
podman run --rm --pull=always docker.io/tonistiigi/binfmt:latest --version
```

These commands only report the downloaded helper's version; they do not install or update the worker's
emulator registration. See the [helper documentation](https://github.com/tonistiigi/binfmt).

On the Linux machine or VM actually running the build, inspect the registration for the target architecture:

```bash
# amd64 target (for example, on an arm64 worker):
cat /proc/sys/fs/binfmt_misc/qemu-x86_64
# arm64 target (for example, on an amd64 worker):
cat /proc/sys/fs/binfmt_misc/qemu-aarch64
```

Check that the entry is enabled and inspect its `interpreter` and `flags`. If the interpreter path exists
on that worker, run that exact binary with `--version`; for example, `/usr/bin/qemu-x86_64 --version`
when that is the registered path. With the `F` flag, the kernel retains the binary opened at registration
time, so the file currently at that path may not be the registered binary. A container-installed path
may not exist on the worker filesystem at all. See [kernel binfmt_misc documentation](https://www.kernel.org/doc/html/latest/admin-guide/binfmt-misc.html).

For Colima, inspect inside the selected Colima VM, not macOS. For remote builders, inspect the remote
worker. Some BuildKit environments supply their own emulators; use that provider's version and update
procedure. Do not treat the helper image version or a system QEMU package version as proof of the active
emulator version. Update registrations only when affected builds and workloads are stopped, then retry
a cross-architecture build; retain the emulation warning even after successful tests.

When building cross or multi-platform images, the `docker` or `podman` command depends on QEMU emulation setup in the build environment. In 
a Linux environment, you can add QEMU support depending on your distribution and releases.  You will also need to setup
the `bin-fmt` support in the container environment.  Note: If you reboot, reset or purge the build system, you will need
to setup again before building cross platform images.  For `podman` the equivalent command is `sudo podman` instead of 
`docker`. 

```bash
$ docker run --rm --privileged multiarch/qemu-user-static --reset -p yes
```

In ARM64, you can use

```bash
$ docker run --privileged --rm tonistiigi/binfmt --install all
```

This will install all the emulated platform binaries.  You need to verify the binaries are actually installed in

```bash
$ ls -l /proc/sys/fs/binfmt_misc/
-rw-r--r--. 1 root root 0 Jan  1 19:55 qemu-aarch64
-rw-r--r--. 1 root root 0 Jan  1 19:55 qemu-arm
-rw-r--r--. 1 root root 0 Jan  1 19:55 qemu-mips64
-rw-r--r--. 1 root root 0 Jan  1 19:55 qemu-mips64el
-rw-r--r--. 1 root root 0 Jan  1 19:55 qemu-ppc64le
-rw-r--r--. 1 root root 0 Jan  1 19:55 qemu-riscv64
-rw-r--r--. 1 root root 0 Jan  1 19:55 qemu-s390x
--w-------. 1 root root 0 Jan  1 19:54 register
-rw-r--r--. 1 root root 0 Jan  1 19:54 status

```

You can verify if you can run a pod using the emulator for a different platform. For example, if you are in a `amd64`
environment and want to run `arm64` images, then you can:

```bash
$ docker run -it --platform linux/arm64 --rm ghcr.io/oracle/oraclelinux:9-slim sh
```
In the terminal session, run `microdnf update`

If the commands are successful, then the emulation is working.  If it fails, then you can 
check `/var/log/messages` or `/var/log/audit/audit.log`  for errors.  Most of the issues are related to `SELinux` settings,
a quick work around is set to `permissive` using:

```bash
$ sudo setenforce 0
```

You may need administrator and security expert to help to solve any SELinux related issue in your environment.

If you want to unregister an particular emulator, you can

```bash
$ sudo echo '-1' > /proc/sys/fs/binfmt_misc/qemu-aarch64
```

For unregistering all emulators

```bash
$ for f in /proc/sys/fs/binfmt_misc/qemu*; do
    sudo echo '-1' > "$f"
  done
```

## Creating image using a single command:

1. Make sure the installers are added to the cache, for example:

```bash
$ imagetool.sh cache addInstaller --type wls --architecture AMD64 --version 14.1.1.0.0 --path /path/to/wls12214-amd-install.zip
$ imagetool.sh cache addInstaller --type wls --architecture ARM64 --version 14.1.1.0.0 --path /path/to/wls12214-arm-install.zip
$ imagetool.sh cache addInstaller --type jdk --architecture AMD64 --version 11u22 --path /path/to/jdk-11u22-amd.tar.gz
$ imagetool.sh cache addInstaller --type jdk --architecture ARM64 --version 11u22 --path /path/to/jdk-11u22-arm.tar.gz
```

2. Create the image:

```bash
$ imagetool.sh create --tag myrepo/wls14110:20250111 --platform linux/arm64,linux/amd64 --version 14.1.1.0.0 --jdkVersion 11u22 --push
```

This command will build the multi-platform image containing both `linux/arm64` and `linux/amd64` in the manifest and push to the repository `myrepo`.

## Creating image using multiple commands:

In case the emulation failed when building cross platform image,  you can always do it manually with multiple commands.

1. Build the `linux/amd64` image in a `amd64` machine and push it to the repository.

```bash
$ imagetool.sh create --tag myrepo/wls14110:20250111-amd64 --platform linux/amd64 --version 14.1.1.0.0 --jdkVersion 11u22
$ docker push myrepo/wls14110:20250111-amd64
```

2. Build the `linux/arm64` image in a `arm64` machine and push it to the repository.

```bash
$ imagetool.sh create --tag myrepo/wls14110:20250111-arm64 --platform linux/arm64 --version 14.1.1.0.0 --jdkVersion 11u22
$ docker push myrepo/wls14110:20250111-arm64
```

3. Create the manifest referencing both published images.

```bash
$ docker manifest create myrepo/wls14110:20250111 \
    myrepo/wls14110:20250111-amd64 myrepo/wls14110:20250111-arm64
```

4. Push the manifest to the repository.

```bash
$ docker manifest push myrepo/wls14110:20250111
```


## Known Problems.

1. Middleware installation or OPatch operations may stop progressing under cross-architecture
emulation. This can occur during file copying, extraction, or patch application. The behavior is
intermittent and is not documented as version-specific.

Inspect the machine that actually executes the build. With Colima, that is the Linux VM, not the
macOS host. QEMU user-mode emulation runs foreign-architecture applications using the Linux kernel;
it is not another full virtual machine. Running emulation inside a VM adds environmental factors,
but neither virtualization nor a particular VM product has been established as the cause.
See [QEMU user-mode emulation](https://www.qemu.org/docs/master/user/main.html).

Before cancelling a suspected hang, collect:

- The last build step and the relevant OUI or OPatch logs.
- Process IDs, parent-child relationships, states, elapsed time, and CPU and I/O changes across samples
  on the build machine. Quiet console output alone is not evidence of a hang.
- Builder, QEMU, kernel, JDK, and OPatch versions, host and target architectures, available memory,
  swap and disk space, and whether the build used cached layers.

Similar Java command lines can occur during normal subprocess creation. They are not sufficient
evidence that a child process is stuck. In some experiments, terminating a child allowed progress
to resume, but this is not a reliable workaround and can leave installation or patching incomplete.
Do not automatically kill processes based on duplicate command lines or elapsed time alone.

Successful retries after restarting the environment or clearing caches do not establish either
action as a fix. Prefer native installation and patching on each target architecture if affected;
a native builder can itself be a VM, provided the target architecture is executed without
cross-architecture emulation.


2. You may encounter `SELinux` security issue, usually it appears some build commands failed.  You can check for errors in `/var/log/messages` and search for
for `QEMU`.  In this case, you need to work with your administrator either relax the security policy or setup customized policy. This is 
environment specific.
