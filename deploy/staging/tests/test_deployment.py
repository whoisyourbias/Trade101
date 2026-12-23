"""외부 GitHub와 AWS에 접속하지 않고 배포 대상과 서버 파일 전환을 검사한다."""
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest


STAGING = Path(__file__).resolve().parents[1]


class DeploymentTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.source = self.root / "source"
        self.source.mkdir()
        self.git("init", "-q", "-b", "main")
        for name in ("backend/app", "frontend/web", "deploy/staging/activate.sh"):
            path = self.source / name
            path.parent.mkdir(parents=True)
            path.write_text(name)
        self.git("add", ".")
        self.git("-c", "user.name=test", "-c", "user.email=test@example.org",
                 "commit", "-qm", "first")
        self.sha = self.git("rev-parse", "HEAD")
        self.git("update-ref", "refs/remotes/origin/main", self.sha)
        gh = self.root / "gh"
        gh.write_text("""#!/bin/sh
case "$2" in
  */workflows/ci.yml/runs?*) echo "$RUN" ;;
  */runs/12/jobs?*) echo "$JOBS" ;;
  *) exit 1 ;;
esac
""")
        gh.chmod(0o755)

    def git(self, *args):
        return subprocess.check_output(["git", *args], cwd=self.source, text=True).strip()

    def verify(self, jobs=("Backend", "Frontend"), trigger="12", **overrides):
        run = dict(id=12, head_sha=self.sha, event="push", head_branch="main", conclusion="success")
        run.update(overrides)
        env = dict(os.environ, PATH=f"{self.root}:{os.environ['PATH']}", SHA=self.sha,
                   GITHUB_REPOSITORY="test/repo", TRIGGER_RUN_ID=trigger,
                   RUN=json.dumps({"workflow_runs": [run]}),
                   JOBS=json.dumps({"jobs": [dict(name=name, conclusion="success") for name in jobs]}))
        result = subprocess.run(["bash", STAGING / "verify-ci.sh"], cwd=self.source,
                                env=env, capture_output=True, text=True)
        return result.returncode

    def test_requires_both_jobs_from_the_same_successful_main_push(self):
        self.assertEqual(0, self.verify())
        self.assertEqual(0, self.verify(trigger=""))
        self.assertNotEqual(0, self.verify(jobs=["Backend"]))
        self.assertNotEqual(0, self.verify(event="pull_request"))
        self.assertNotEqual(0, self.verify(conclusion="failure", trigger=""))
        self.assertNotEqual(0, self.verify(trigger="11"))
        self.assertNotEqual(0, self.verify(head_sha="a" * 40))

    def test_old_main_revision_requires_manual_deployment(self):
        self.git("-c", "user.name=test", "-c", "user.email=test@example.org",
                 "commit", "--allow-empty", "-qm", "new main")
        self.git("update-ref", "refs/remotes/origin/main", "HEAD")
        self.assertNotEqual(0, self.verify())
        self.assertEqual(0, self.verify(trigger=""))

    def activate(self, status):
        live = self.root / "repo/deploy/staging"
        live.mkdir(parents=True)
        (live / "old").touch()
        incoming = self.root / "release/deploy/staging"
        incoming.mkdir(parents=True)
        script = incoming / "activate.sh"
        script.write_bytes((STAGING / "activate.sh").read_bytes())
        deploy = incoming / "deploy.sh"
        deploy.write_text(f'#!/bin/sh\necho "$@" > versions\nexit {status}\n')
        deploy.chmod(0o755)
        result = subprocess.run(["bash", script, self.sha], cwd=self.root)
        self.assertEqual(status, result.returncode)
        return live

    def test_first_deployment_from_copied_files(self):
        live = self.activate(0)
        self.assertTrue((live / "activate.sh").exists())
        self.assertTrue((self.root / "release/previous/old").exists())
        self.assertEqual(self.sha, (self.root / "revision").read_text().strip())
        expected = [self.git("rev-parse", f"HEAD:{name}")[:16] for name in ("backend", "frontend")]
        self.assertEqual(expected, (self.root / "versions").read_text().split())

    def test_failed_deployment_restores_boot_files_and_revision(self):
        (self.root / "revision").write_text("previous")
        live = self.activate(1)
        self.assertTrue((live / "old").exists())
        self.assertEqual("previous", (self.root / "revision").read_text())
