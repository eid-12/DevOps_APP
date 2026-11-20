// Local CI for CloudBase on the Jenkins in jenkins/. Mirrors the pull-request checks of
// .github/workflows/ci-cd.yml. It never pushes images or touches production: GitHub Actions deploys.
pipeline {
  agent any
  options {
    timestamps()
    timeout(time: 60, unit: 'MINUTES')
    disableConcurrentBuilds()
    buildDiscarder(logRotator(numToKeepStr: '20'))
  }
  environment {
    // Pipeline containers run as the jenkins uid; keep tool caches inside the workspace.
    HOME = "${WORKSPACE}/.home"
  }
  stages {
    stage('Checks') {
      parallel {
        stage('Backend tests (JDK 17)') {
          agent {
            docker {
              image 'maven:3.9-eclipse-temurin-17'
              reuseNode true
            }
          }
          steps {
            dir('backend') {
              sh '''
                # Non-secret fixture proves the packaging exclusion works even when local config exists.
                printf '%s\\n' 'packaging.regression.sentinel=non-secret-test-only' > src/main/resources/application-local.properties
                mvn -B -ntp -Dmaven.repo.local="$WORKSPACE/.m2" clean verify
                rm -f src/main/resources/application-local.properties
                if jar tf target/cloudbase-backend-0.0.1-SNAPSHOT.jar | grep -Eq '^BOOT-INF/classes/application-local\\.'; then
                  echo "Local operator configuration must not be packaged"
                  exit 1
                fi
              '''
            }
          }
          post {
            always {
              junit allowEmptyResults: true, testResults: 'backend/target/surefire-reports/*.xml'
            }
          }
        }
        stage('Frontend build') {
          agent {
            docker {
              image 'node:22-bookworm-slim'
              reuseNode true
            }
          }
          steps {
            dir('frontend') {
              sh '''
                export npm_config_cache="$WORKSPACE/.npm"
                npm ci
                npm audit --omit=dev --audit-level=high
                npm run build
              '''
            }
          }
        }
        stage('Deploy script tests') {
          agent {
            dockerfile {
              dir 'jenkins/agents'
              filename 'deploy-tests.Dockerfile'
              reuseNode true
            }
          }
          steps {
            sh 'shellcheck deploy/portainer-deploy.sh deploy/test/run-tests.sh'
            sh 'bash deploy/test/run-tests.sh'
          }
        }
      }
    }
    stage('Docker images build (no push)') {
      steps {
        sh '''
          docker build -t "cloudbase-backend:jenkins-$BUILD_NUMBER" backend
          docker build -t "cloudbase-frontend:jenkins-$BUILD_NUMBER" frontend
        '''
      }
      post {
        always {
          sh 'docker image rm -f "cloudbase-backend:jenkins-$BUILD_NUMBER" "cloudbase-frontend:jenkins-$BUILD_NUMBER" || true'
        }
      }
    }
  }
}
