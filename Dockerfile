# compile source
FROM maven:3.9.8-amazoncorretto-21 as build

WORKDIR /workspace/app

# prepare for build
COPY pom.xml pom.xml
COPY lib lib

# build dependencies in separate layer (for caching purposes)
RUN mvn dependency:go-offline -B

# copy source (this layer is rebuild everytime there are changes to code)
COPY src src

# actually compile
RUN mvn package -DskipTests

# now build deployment image
# Låst til Corretto 21.0.13.1.2 (CVE-2026-114938), så en cachet sårbar base ikke genbruges
FROM amazoncorretto:21@sha256:3284a05cb82e9bceb4857f9d70788a6f72681d9070b550ae5f477b5e3dc81a5c

RUN dnf install -y shadow-utils \
	&& groupadd -g 1000 app \
	&& useradd -u 1000 -g 1000 -d /runtime -M -s /sbin/nologin app \
	&& dnf clean all

ENV TZ=Europe/Copenhagen

VOLUME /tmp
ARG TARGET=/workspace/app/target
COPY --from=build ${TARGET}/medcom-mailbox-1.0.0.jar .

COPY /deploy .
RUN chmod 755 run.sh

EXPOSE 8385

# Arbejdsmappen forbliver /, da deployments monterer config på /config
USER 1000:1000
ENTRYPOINT ["/bin/bash", "run.sh"]
