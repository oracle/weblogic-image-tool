---
hideHeader: true
---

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

For detailed information, see [Image Tool]({{% relref "/userguide/tools/_index.md" %}}).

***
### Current production release

WebLogic Image Tool version and release information can be found [here](https://github.com/oracle/weblogic-image-tool/releases).

***
### Recent changes and known issues

See the [Release Notes](https://github.com/oracle/weblogic-image-tool/releases/)
for issues and important information.


### About this documentation

* Use the [Quick Start]({{% relref "/quickstart/quickstart.md" %}}) guide to create a Linux based WebLogic container image.
* The [User Guide]({{% relref "/userguide/" %}}) contains detailed usage information, including command options and usage scenarios.
* The [Samples]({{% relref "/samples/" %}}) provide typical and informative use cases.
* The [Developer Guide]({{% relref "/developer/" %}}) provides details for people who want to understand how WIT is built. Those
who wish to contribute to the WebLogic Image Tool code will find useful information [here]({{% relref "/developer/contribute.md" %}}).


### Related projects

* [WebLogic Kubernetes Operator](https://oracle.github.io/weblogic-kubernetes-operator/)
* [WebLogic Deploy Tooling](https://oracle.github.io/weblogic-deploy-tooling/)
* [WebLogic Kubernetes Toolkit UI](https://oracle.github.io/weblogic-toolkit-ui/)
* [WebLogic Monitoring Exporter](https://github.com/oracle/weblogic-monitoring-exporter)
* [WebLogic Remote Console](https://oracle.github.io/weblogic-remote-console/)

### Supported Fusion Middleware (FMW) products
Use WebLogic Image Tool to create, update, and rebase the following FMW product images:

* Oracle WebLogic Server (WLS)
* Fusion Middleware Infrastructure (FMW)
* Oracle Identity Manager (IDM)
* Oracle Managed File Transfer (MFT)
* Oracle Access Management (OAM)
* Oracle Data Integrator (ODI)
* Oracle HTTP Server (OHS)
* Oracle Internet Directory (OID)
* Oracle Identity Governance (OIG)
* Oracle Service Bus (OSB)
* Oracle Unified Directory (OUD)
* Oracle SOA Suite (SOA)
* Universal Content Management (UCM)
* Oracle WebCenter Content (WCC)
* Oracle WebCenter Portal (WCP)
* Oracle WebCenter Sites (WCS)
