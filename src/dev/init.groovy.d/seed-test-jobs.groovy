/*
 * Seed script for the local test Jenkins (mvn -Pdev hpi:run).
 *
 * Maven copies this file to work/init.groovy.d/ (phase "initialize"); Jenkins runs it on every start.
 *
 * It creates the multibranch pipeline "demo-multibranch" on top of the in-memory mock SCM of
 * scm-api: repository "demo-app" with branch "master" and five pull requests (jobs CR-1 .. CR-5).
 * Every Jenkinsfile has the stages "Build" (prepare-build, run-build) and "Test" (prepare-test,
 * run-test); each sub-stage sleeps a random 10 to 20 seconds, "run-test" runs exclusively (lock).
 * The stage "Deploy" runs on master only (Declarative "when"), the pull requests show it as SKIPPED.
 * The view "Job Queue" is configured to mirror the pull request jobs of that project plus the
 * branch master (branch pattern "master"; set again on every start if the field is empty).
 * The column "Current Builds" is added after "Last Build Start" if the view does not have it.
 *
 * The mock SCM keeps its data in memory only. On every start the repository is recreated and the
 * project re-indexed, which builds all branches and pull requests once.
 * The mock SCM is only on the classpath with the Maven profile "dev"; without it the script does nothing.
 */
import io.jenkins.plugins.jobqueueview.CurrentBuildsColumn
import io.jenkins.plugins.jobqueueview.JobQueueView
import io.jenkins.plugins.jobqueueview.LastBuildStartColumn
import jenkins.branch.BranchSource
import jenkins.model.Jenkins
import jenkins.scm.api.mixin.ChangeRequestCheckoutStrategy
import jenkins.scm.api.trait.SCMSourceTrait
import org.jenkinsci.plugins.workflow.multibranch.WorkflowMultiBranchProject

final String CONTROLLER_ID = 'demo'
final String REPO = 'demo-app'
final String PROJECT = 'demo-multibranch'
final String VIEW = 'Job Queue'
final int PULL_REQUESTS = 5

def jenkins = Jenkins.get()
def cl = jenkins.pluginManager.uberClassLoader

Class controllerClass
try {
    controllerClass = cl.loadClass('jenkins.scm.impl.mock.MockSCMController')
} catch (ClassNotFoundException e) {
    println '[seed] mock SCM not on the classpath, skipping the demo multibranch pipeline (start with: mvn -Pdev hpi:run)'
    return
}

// Stages "Build" (prepare-build, run-build) and "Test" (prepare-test, run-test).
// Every sub-stage sleeps a random 10 to 20 seconds. "run-test" takes the lock "run-test" inside its steps,
// so only one build at a time runs it; the others show WAITING in that stage.
// "Deploy" runs on master only; the pull requests skip it (SKIPPED in the mini pipeline).
def jenkinsfile = '''\
def randomSleep(String stageName) {
    int seconds = 10 + new Random().nextInt(11)   // 10..20
    echo "${stageName}: sleeping ${seconds} s"
    sleep time: seconds, unit: 'SECONDS'
}

pipeline {
    agent any
    stages {
        stage('Build') {
            stages {
                stage('prepare-build') {
                    steps {
                        randomSleep('prepare-build')
                    }
                }
                stage('run-build') {
                    steps {
                        randomSleep('run-build')
                    }
                }
            }
        }
        stage('Test') {
            stages {
                stage('prepare-test') {
                    steps {
                        randomSleep('prepare-test')
                    }
                }
                stage('run-test') {
                    steps {
                        lock('run-test') {
                            randomSleep('run-test')
                        }
                    }
                }
            }
        }
        stage('Deploy') {
            when {
                branch 'master'
            }
            steps {
                randomSleep('Deploy')
            }
        }
    }
}
'''

// ---- mock repository (in memory, recreated after every restart)
def scm = controllerClass.lookup(CONTROLLER_ID) ?: controllerClass.recreate(CONTROLLER_ID)
if (!scm.listRepositories().contains(REPO)) {
    scm.createRepository(REPO)
    scm.addFile(REPO, 'master', 'Add Jenkinsfile', 'Jenkinsfile', jenkinsfile.getBytes('UTF-8'))
    PULL_REQUESTS.times { i ->
        Integer pr = scm.openChangeRequest(REPO, 'master')
        scm.addFile(REPO, "change-request/${pr}", "Change ${pr}", "change-${pr}.txt", "PR ${pr}\n".getBytes('UTF-8'))
    }
    println "[seed] mock repository ${REPO}: master + ${PULL_REQUESTS} pull requests"
}

// ---- multibranch pipeline
def project = jenkins.getItem(PROJECT)
if (project == null) {
    project = jenkins.createProject(WorkflowMultiBranchProject, PROJECT)
    project.description = 'Demo: mock repository with branch master and pull requests CR-1 .. CR-5.'
    println "[seed] created multibranch pipeline ${PROJECT}"
}
if (project.sourcesList.isEmpty()) {
    def branches = cl.loadClass('jenkins.scm.impl.mock.MockSCMDiscoverBranches').getConstructor().newInstance()
    def changeRequests = cl.loadClass('jenkins.scm.impl.mock.MockSCMDiscoverChangeRequests')
            .getConstructor(ChangeRequestCheckoutStrategy[].class)
            .newInstance([[ChangeRequestCheckoutStrategy.HEAD] as ChangeRequestCheckoutStrategy[]] as Object[])
    def source = cl.loadClass('jenkins.scm.impl.mock.MockSCMSource')
            .getConstructor(controllerClass, String, SCMSourceTrait[].class)
            .newInstance([scm, REPO, [branches, changeRequests] as SCMSourceTrait[]] as Object[])
    project.sourcesList.add(new BranchSource(source))
    project.save()
    println "[seed] ${PROJECT}: added mock SCM source ${REPO}"
}
project.scheduleBuild2(0) // branch indexing, builds master and all pull requests

// ---- view
def view = jenkins.getView(VIEW)
if (view == null) {
    view = new JobQueueView(VIEW)
    jenkins.addView(view)
}
if (view instanceof JobQueueView && (view.multibranchProject == null || view.branchIncludes == null)) {
    if (view.multibranchProject == null) {
        view.multibranchProject = PROJECT
    }
    if (view.branchIncludes == null) {
        view.branchIncludes = 'master'
    }
    jenkins.save()
    println "[seed] view \"${VIEW}\" shows the pull requests of ${view.multibranchProject} and the branches \"${view.branchIncludes}\""
}
if (view instanceof JobQueueView && !view.columns.any { it instanceof CurrentBuildsColumn }) {
    def columns = new ArrayList(view.columns)
    int at = columns.findIndexOf { it instanceof LastBuildStartColumn }
    columns.add(at < 0 ? columns.size() : at + 1, new CurrentBuildsColumn())
    view.columns.replaceBy(columns)
    jenkins.save()
    println "[seed] view \"${VIEW}\": added column \"Current Builds\""
}
