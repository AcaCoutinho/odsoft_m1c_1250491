// Shows or changes who sees the related books of the library in a running environment (feature.sh), without a build or a deploy.
// Its own Pipeline job, only run by hand, Script Path project-2-source/Jenkinsfile.feature. STATE=off is the kill switch.
// Uses the same secret file credentials as the deploys, lms-<env>-secrets. The build says who asked for the change.

pipeline {
    agent any

    options {
        timeout(time: 5, unit: 'MINUTES')
        buildDiscarder(logRotator(numToKeepStr: '50'))
    }

    parameters {
        choice(name: 'ENVIRONMENT', choices: ['staging', 'prod', 'dev'], description: 'Where')
        choice(name: 'STATE', choices: ['show', 'off', 'dark', 'beta', 'on', 'report'], description: 'off: nobody. dark: runs, nobody sees it. beta: only BETA_USERS. on: everybody. show and report change nothing.')
        string(name: 'BETA_USERS', defaultValue: '', description: 'Only for beta: usernames separated by spaces. Empty keeps the current ones.')
    }

    stages {
        stage('Feature') {
            steps {
                script { currentBuild.description = "${params.ENVIRONMENT}: ${params.STATE} ${params.BETA_USERS}" }
                // No lock: the kill switch must not wait for a deploy to end
                withCredentials([file(credentialsId: "lms-${params.ENVIRONMENT}-secrets", variable: 'SECRETS_FILE')]) {
                    sh '''
                        set -f
                        [ "$STATE" = beta ] || BETA_USERS=
                        project-2-source/feature.sh "$ENVIRONMENT" "$STATE" $BETA_USERS
                    '''
                }
            }
        }
    }
}
