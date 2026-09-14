---
title: "Configuration"
date: 2024-04-16T08:00:00-05:00
draft: false
weight: 5
description: "Learn about advanced configuration of the Image Tool."
---

The default configuration is typically adequate for common use. But, the following environment variables are provided for
non-typical use cases when the default values are insufficient.  

### Saved defaults and command-line overrides

Use `imagetool config set --name buildEngine /usr/bin/podman` to select the build executable.
The `containerEngine` setting selects the executable used for image inspection; when unset, it falls back to `buildEngine`.
Both default to `docker` when neither is configured.

An explicit `--builder` overrides both saved engine settings. Otherwise, `WLSIMG_BUILDER` takes precedence over the
saved settings for both building and inspection.

Saved `defaultWLSVersion` and `defaultJDKVersion` values apply when the corresponding `--version` and `--jdkVersion`
options are omitted. Explicit command-line versions always take precedence, even when they equal the built-in defaults.

### Environment variables

- `WLSIMG_BLDDIR` - During the build process, Image Tool creates a Docker context directory where it will create a Dockerfile and copy necessary files for the container image build. Setting this variable to another directory overrides the default of the user's home directory as the parent folder of the Docker context directory.
- `WLSIMG_BUILDER` - As an alternative to the command-line argument `--builder`, this variable can be used to override the tool to process the Dockerfile (such as`docker` or `podman`). The provided value should be the full path to the executable. For example, `WLSIMG_BUILDER="/usr/bin/docker"`.
- `WLSIMG_CACHEDIR` - Overrides `$HOME/.imagetool` as the directory for `settings.yaml`, `installers.yaml`, and `patches.yaml`. Both configuration and cache commands use this location. A newly initialized cache downloads patches into `downloaded_patches` under this directory; an explicit `patchDirectory` setting takes precedence.
- `WLSIMG_OS_PACKAGES` - There are several packages and libraries that are required by the WebLogic Kubernetes Toolkit. The default packages included at build time are `gzip tar unzip libaio libnsl jq findutils diffutils`. The names for those libraries can be different depending on your preferred Linux distribution or OS version. The value that you provide in this environment variable will be used in place of the default package list.
