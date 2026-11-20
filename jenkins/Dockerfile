FROM jenkins/jenkins:lts-jdk21

USER root
# git for checkouts, docker CLI to drive the Docker-in-Docker daemon (DOCKER_HOST=tcp://docker:2376).
RUN apt-get update \
 && apt-get install -y --no-install-recommends ca-certificates curl git gnupg lsb-release \
 && install -m 0755 -d /etc/apt/keyrings \
 && curl -fsSLo /etc/apt/keyrings/docker.asc https://download.docker.com/linux/debian/gpg \
 && echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.asc] https://download.docker.com/linux/debian $(lsb_release -cs) stable" \
      > /etc/apt/sources.list.d/docker.list \
 && apt-get update \
 && apt-get install -y --no-install-recommends docker-ce-cli \
 && rm -rf /var/lib/apt/lists/*
USER jenkins

# Plugins and configuration are baked in, so there is no setup wizard: the admin user and the
# "cloudbase" pipeline job come from casc/jenkins.yaml on every start.
COPY --chown=jenkins:jenkins plugins.txt /usr/share/jenkins/ref/plugins.txt
RUN jenkins-plugin-cli --plugin-file /usr/share/jenkins/ref/plugins.txt
COPY --chown=jenkins:jenkins casc/ /usr/share/jenkins/casc/

ENV JAVA_OPTS="-Djenkins.install.runSetupWizard=false" \
    CASC_JENKINS_CONFIG=/usr/share/jenkins/casc/jenkins.yaml
