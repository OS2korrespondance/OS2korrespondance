#!/bin/bash

# FHIR-valideringens to IG-kæder fylder ca. 300 MB; JAVA_OPTS står efter, så driften kan overstyre heapen.
exec java -Xmx1g ${JAVA_OPTS:-} -Dloader.path=config/* -jar medcom-mailbox-1.0.0.jar
