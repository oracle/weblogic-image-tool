# WebLogic Image Tool

Oracle is finding ways for organizations using WebLogic Server to run important workloads, to move those workloads into
the cloud, and to simplify and speed up the application deployment life cycle. By adopting industry standards, such as Docker
and Kubernetes, WebLogic now runs in a cloud neutral infrastructure.  To help simplify and automate the creation of
container images for WebLogic Server, we are providing this open source WebLogic Image Tool (WIT).  

WIT lets you create Linux container images with a JDK and WebLogic Server, apply middleware patches,
and update existing images.

With the Image Tool you can:

* Create a container image with the requested Java and WebLogic software.
* Create a new image by applying middleware patches to an existing image.
* Create an auxiliary image containing WebLogic Deploy Tooling, models, archives, and variables.

Domain-in-Image support has been removed. The `create` and `update` commands no longer accept WDT options,
including `--wdtModelOnly`. Use `createAuxImage` to package WDT and domain configuration separately.

For detailed information, see [Image Tool](https://oracle.github.io/weblogic-image-tool/userguide/tools/).

***
### Current production release

WebLogic Image Tool version and release information can be found [here](https://github.com/oracle/weblogic-image-tool/releases).

**NOTE**: The upcoming change to Oracle Support's recommended patches list will require  
Image Tool 1.9.11 in order to use `--recommendedPatches` or `--latestPSU`.

## Documentation

Documentation for WebLogic Image Tool is [available here](https://oracle.github.io/weblogic-image-tool/).

This documentation includes information for users and for developers.

## Related projects

* [WebLogic Kubernetes Operator](https://github.com/oracle/weblogic-kubernetes-operator)
* [WebLogic Deploy Tooling](https://github.com/oracle/weblogic-deploy-tooling)
* [WebLogic Kubernetes Toolkit UI](https://github.com/oracle/weblogic-toolkit-ui)
* [WebLogic Monitoring Exporter](https://github.com/oracle/weblogic-monitoring-exporter)
* [WebLogic Logging Exporter](https://github.com/oracle/weblogic-logging-exporter)
* [WebLogic Remote Console](https://github.com/oracle/weblogic-remote-console)

## Contributing

This project welcomes contributions from the community. Before submitting a pull
request, please [review our contribution guide](./CONTRIBUTING.md).

## Security

Please consult the [security guide](./SECURITY.md) for our responsible security
vulnerability disclosure process.

## License

Copyright (c) 2019, 2026 Oracle and/or its affiliates.

Released under the Universal Permissive License v1.0 as shown at
<https://oss.oracle.com/licenses/upl/>.
