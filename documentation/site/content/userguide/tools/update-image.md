---
title: "Update Image"
date: 2024-04-11
draft: false
weight: 4
description: "The update command creates a new container image by applying WebLogic patches to an existing image."
---

After you have created a container image with the Image Tool, you may want to change it from time to time.  Use the `update`
command to update the existing container images created with the Image Tool.  For example, you may want to:

* Apply a WebLogic patch
* Apply the latest PSU from Oracle

**NOTE**: The WebLogic Image Tool does not support a Stack Patch Bundle (SPB; see Doc ID [2764636.1](https://support.oracle.com/rs?type=doc&id=2764636.1)), because an SPB is _not_ a patch but a mechanism for applying all PSU and recommended CPU and SPU patches to a WebLogic Server installation.

The required options for the `update` command are marked.

Domain-in-Image support has been removed. This command no longer accepts `--wdt*` options
(including `--wdtModelOnly`) or `--resourceTemplates`. Use
[`createAuxImage`](../create-aux-image) to package WDT, models, archives, and variables separately.
The `before-wdt-command` and `after-wdt-command` build sections are no longer supported.

Under cross-architecture emulation, OPatch operations may hang intermittently even if the base image
built successfully. This limitation is not version-specific. See [multi-platform build limitations](../multiplatform-build).

```
Usage: imagetool update [OPTIONS]
Update WebLogic Docker image with selected patches

```
| Parameter | Definition | Default |
| --- | --- | --- |
| `--fromImage` | (Required) Container image to be extended. The provided image MUST contain an Oracle Home with middleware installed. The `fromImage` option serves as a starting point for the new image to be created. |  |
| `--tag` | (Required) Tag for the final build image. Example: `store/oracle/weblogic:14.1.2.0.0` |  |
| `--additionalBuildCommands` | Path to a file with additional build commands. For more details, see [Additional information](#--additionalbuildcommands). | |
| `--additionalBuildFiles` | Additional files that are required by your `additionalBuildCommands`.  A comma separated list of files that should be copied to the build context. See [Additional information](#--additionalbuildfiles). |  |
| `--builder`, `-b` | Executable to process the Dockerfile. Use the full path of the executable if not on your path. Overrides environment and saved engine settings for both building and inspection. | `WLSIMG_BUILDER`, then configured `buildEngine`, then `docker`. |
| `--buildNetwork` | Networking mode for the RUN instructions during the image build.  See `--network` for Docker `build`. | |
| `--chown` | `userid:groupid` to be used for creating files and applying middleware patches within the image. The userid and groupid must already exist in the image. | Defaults to the user and group of the Oracle Home in the provided image. |
| `--dryRun` | Skip Docker build execution and print the Dockerfile to stdout. | |
| `--httpProxyUrl` | Proxy for the HTTP protocol. Example: `http://myproxy:80` or `http:user:passwd@myproxy:8080` |  |
| `--httpsProxyUrl` | Proxy for the HTTPS protocol. Example: `https://myproxy:80` or `https:user:passwd@myproxy:8080` |  |
| `--latestPSU` | (DEPRECATED) Find and apply the latest PatchSet Update, see [Additional information](#--latestpsu). |  |
| `--opatchBugNumber` | The patch number for OPatch (patching OPatch). The default is dependent on the product install being patched, 28186730 for <=14.1.2.0.0 or 38256237 for 15.1.1 and Jakarta based releases | `28186730` or `38256237` |
| `--password` | Request password for the Oracle Support `--user` on STDIN, see `--user`. |  |
| `--passwordEnv` | Environment variable containing the Oracle Support password, see `--user`. |  |
| `--passwordFile` | Path to a file containing just the Oracle Support password, see `--user`.  |  |
| `--patches` | Comma separated list of patch IDs. Example: `12345678,87654321` |  |
| `--platform` | Comma-separated target platforms: `linux/amd64`, `linux/arm64`, or both. Accepts shorthand `amd64` and `arm64`. `Generic` is only valid for cached artifacts, not image targets. See [multi-platform builds](../multiplatform-build). |
| `--useBuildx` | Use Docker Buildx (default: true). Set `--useBuildx=false` for plain single-platform Docker builds. Podman does not use Buildx. |
| `--load` | Load the Docker result locally; multiple platforms require a compatible image store. |
| `--push` | Publish the result to its registry after a successful build. Never implicit. |
| `--pull` | Always attempt to pull a newer version of base images during the build. | |
| `--recommendedPatches` | (DEPRECATED) Find and apply the latest PatchSet Update and recommended patches. This takes precedence over `--latestPSU`. See [Additional information](#--recommendedpatches). |  |
| `--skipcleanup` | Do not delete the build context folder, intermediate images, and failed build containers. For debugging purposes. |  |
| `--strictPatchOrdering` | Instruct OPatch to apply patches one at a time (uses `apply` instead of `napply`). |  |
| `--target` | Select the target environment in which the created image will be used. Supported values: `Default` (Docker/Kubernetes), `OpenShift`. See [Additional information](#--target). | `Default` |
| `--type` | Installer type. Supported values: `WLS`, `WLSDEV`, `WLSSLIM`, `FMW`, `IDM`, `MFT`, `OAM`, `ODI`, `OHS`, `OIG`, `OUD`, `OUD_WLS`, `OID`, `OSB`, `SOA`, `SOA_OSB`, `SOA_OSB_B2B`, `WCC`, `WCP`, `WCS`  | `WLS`  |
| `--user` | Oracle support email ID. When supplying `user`, you must supply the password either as an environment variable using `--passwordEnv`, or as a file using `--passwordFile`, or interactively, on the command line with `--password`. |  |

### Additional information

#### `--additionalBuildCommands`

This is an advanced option that let's you provide additional commands to the Docker build step.  
The input for this parameter is a simple text file that contains one or more of the valid sections. Valid sections for update:

| Section | Available Variables | Build Stage | Timing |
| --- | --- | --- | --- |
| `final-build-commands` | `JAVA_HOME` `ORACLE_HOME` | Final image | After all Image Tool actions are complete, and just before the container image is finalized. |

The new image inherits files and environment settings from `--fromImage`, including any existing domain.
Patching does not run WDT to create, update, or delete that domain.

Each section can contain one or more valid Dockerfile commands and would look like the following:

```dockerfile
[final-build-commands]
COPY --chown=oracle:oracle files/my_additional_file.txt /u01
LABEL owner="middleware team"
```

#### `--additionalBuildFiles`

This option provides a way to supply additional files to the image build command.
All provided files and directories are copied directly under the `files` subfolder of the build context.  
To get those files into the image, additional build commands must be provided using the `additionalBuildCommands` options.
Access to these files using a build command, such as `COPY` or `ADD`, should use the original filename
with the folder prefix, `files/`.  For example, if the
original file was provided as `--additionalBuildFiles /scratch/test1/convenience.sh`, the Docker build command `COPY`
provided in `--additionalBuildCommands` should look like
`COPY --chown=oracle:oracle files/convenience.sh /my/internal/image/location`.  
Use the `final-build-commands` section to copy additional files into the updated image.

#### `--latestPSU`

The `latestPSU` option will continue to be supported for the CREATE and REBASE option, but has been deprecated for use in the
UPDATE option.  Because of the number of patches and their size, using `latestPSU` as an update to an existing image can
increase the size of the image _significantly_, and is not recommended.

#### `--recommendedPatches`

The `recommendedPatches` option will continue to be supported for the CREATE and REBASE option, but has been deprecated for use in the
UPDATE option.  Because of the number of patches and their size, using `recommendedPatches` as an update to an existing image can
increase the size of the image _significantly_, and is not recommended.

#### `--target`

The `--target` option is retained for target-environment settings. For `update`, file ownership is
inherited from the Oracle Home in `--fromImage`; this command does not adjust domain permissions.

#### Use an argument file

You can save all arguments passed for the Image Tool in a file, then use the file as a parameter.

For example, create a file called `build_args`:

```bash
update
--fromImage weblogic:14.1.4.0.0
--tag wls:141200-patched
--patches 123456
--user acmeuser@mycompany.com
--passwordEnv MYPWD

```

Use it on the command line, as follows:

```bash
$ imagetool @/path/to/build_args
```


### Usage scenarios

**Note**: Use `--passwordEnv` or `--passwordFile` instead of `--password`.

- Update an image named `sample:1.0` by applying the latest PSU and tag it as `sample:1.1`.
    ```bash
    $ imagetool update --fromImage sample:1.0 --tag sample:1.1 --latestPSU --user test@xyz.com --passwordEnv MYVAR
    ```

- Update an image named `sample:1.0` with the selected patches applied and tag it as `sample:1.1`.
    ```bash
    $ imagetool update --fromImage sample:1.0 --tag sample:1.1 --user test@xyz.com --password hello --patches 12345678,87654321
    ```
