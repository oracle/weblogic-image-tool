---
title: "Package WDT in an auxiliary image"
date: 2026-09-16
draft: false
weight: 4
description: "Package WDT and domain configuration separately from the WebLogic software image."
---

Domain-in-Image support has been removed. The `create` and `update` commands no longer accept
`--wdt*` options, including `--wdtModelOnly`. Use an auxiliary image for WDT and domain configuration.

### Steps

1. Create the WebLogic software image as directed in the [Quick Start]({{% relref "/quickstart/quickstart.md" %}}) guide.
2. Package WDT and your models in a separate auxiliary image:

   ```bash
   imagetool createAuxImage --tag my-domain-config:1 \
     --wdtModel /home/acmeuser/wdt/domain.yaml \
     --wdtArchive /home/acmeuser/wdt/domain.zip \
     --wdtVariables /home/acmeuser/wdt/domain.properties
   ```

   This packages the latest WDT release by default; it does not execute WDT or create a domain.
   Specify `--wdtVersion` to select a cached WDT version, or `--wdtVersion NONE` to package only configuration files.

See [Create Auxiliary Image]({{% relref "/userguide/tools/create-aux-image.md" %}}) for options.
