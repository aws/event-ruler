#!/usr/bin/env python3
"""Tests for perf-compare.sh.

Run: python3 scripts/test_perf_compare.py

Each test runs the script as a program in a git repository that the test
makes, against a stand-in for mvn that records which commit is checked out
when the script calls it. No test builds the project or reaches a network.
"""

import json
import os
import shlex
import shutil
import subprocess
import sys
import tempfile
import unittest

SCRIPT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "perf-compare.sh")
HARNESS = "src/test/software/amazon/event/ruler/StableBenchmarks.java"
FIXED_ARGUMENTS = ["clean", "test", "-Dtest=StableBenchmarks", "-Druler.perf.run=true"]

MVN_STUB = """import json, os, subprocess, sys
here = os.path.dirname(os.path.abspath(__file__))
commit = subprocess.check_output(["git", "rev-parse", "HEAD"]).decode().strip()
with open(os.path.join(here, "calls"), "a") as calls:
    calls.write(json.dumps({"commit": commit, "arguments": sys.argv[1:]}) + "\\n")
with open(os.path.join(here, "calls")) as calls:
    number = len(calls.readlines())
if os.path.exists(os.path.join(here, "call-%d-fails" % number)):
    sys.exit("the build failed")
csv = [a.split("=", 1)[1] for a in sys.argv[1:] if a.startswith("-Druler.perf.csv=")][0]
with open("events-per-second") as source:
    mean = source.read().strip()
with open(csv, "w") as out:
    out.write("rule_type,mean_eps,stddev_eps,rel_stddev_pct,min_eps,max_eps,samples\\n")
    out.write("EXACT,%s.00,1.00,1.0000,%s.00,%s.00,%s.00\\n" % (mean, mean, mean, mean))
"""


class PerfCompareTest(unittest.TestCase):
    """The repository has main at the commit "base", and the branch feature two
    commits ahead of it, at "two", with "one" between. feature is checked out,
    and the branch checked out before it is earlier, at the commit "earlier"."""

    def setUp(self):
        self.root = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.root)
        self.stub = os.path.join(self.root, "stub")
        self.repository = os.path.join(self.root, "repository")
        os.makedirs(self.stub)
        os.makedirs(os.path.join(self.repository, os.path.dirname(HARNESS)))
        mvn = os.path.join(self.stub, "mvn")
        with open(mvn + ".py", "w") as program:
            program.write(MVN_STUB)
        with open(mvn, "w") as stub:
            stub.write('#!/bin/sh\nexec %s -E %s "$@"\n' % (shlex.quote(sys.executable), shlex.quote(mvn + ".py")))
        os.chmod(mvn, 0o755)
        self.environment = {
            "PATH": self.stub + os.pathsep + os.environ["PATH"],
            "HOME": self.root,
            "GIT_CONFIG_GLOBAL": os.devnull,
            "GIT_CONFIG_NOSYSTEM": "1",
            "GIT_AUTHOR_NAME": "A Test",
            "GIT_AUTHOR_EMAIL": "test@example.com",
            "GIT_COMMITTER_NAME": "A Test",
            "GIT_COMMITTER_EMAIL": "test@example.com",
            "OUT_DIR": os.path.join(self.root, "out"),
        }
        self.commits = {}
        self.git("init", "--quiet")
        self.git("symbolic-ref", "HEAD", "refs/heads/main")
        with open(os.path.join(self.repository, HARNESS), "w") as harness:
            harness.write("// The script only looks for this file.\n")
        self.commit("base", 100)
        self.git("checkout", "--quiet", "-b", "earlier")
        self.commit("earlier", 80)
        self.git("checkout", "--quiet", "-b", "feature", "main")
        self.commit("one", 120)
        self.commit("two", 150)

    def git(self, *arguments):
        return subprocess.run(
            ["git"] + list(arguments), cwd=self.repository, env=self.environment, check=True,
            stdout=subprocess.PIPE, stderr=subprocess.STDOUT, universal_newlines=True, timeout=60).stdout.strip()

    def commit(self, name, events_per_second):
        with open(os.path.join(self.repository, "events-per-second"), "w") as source:
            source.write("%d\n" % events_per_second)
        self.git("add", "--all")
        self.git("commit", "--quiet", "--message", name)
        self.commits[self.git("rev-parse", "HEAD")] = name

    def compare(self, *arguments):
        return subprocess.run(
            ["bash", SCRIPT] + list(arguments), cwd=self.repository, env=self.environment,
            stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.PIPE, universal_newlines=True,
            timeout=60)

    def calls(self):
        path = os.path.join(self.stub, "calls")
        if not os.path.exists(path):
            return []
        with open(path) as calls:
            return [json.loads(line) for line in calls]

    def measured(self):
        return [self.commits[call["commit"]] for call in self.calls()]

    def checked_out(self):
        head = self.git("rev-parse", "--abbrev-ref", "HEAD")
        return self.commits[self.git("rev-parse", "HEAD")] if head == "HEAD" else head

    def row(self, run):
        return [line.split()[:5] for line in run.stdout.splitlines() if line.startswith("EXACT")]

    def assert_refused(self, ref):
        run = self.compare("main", ref)
        self.assertEqual(run.returncode, 1, run.stdout + run.stderr)
        self.assertIn("Error: <after-ref> cannot be '-' or hold '@{': %s\n" % ref, run.stderr)
        self.assertEqual(self.calls(), [])
        self.assertFalse(os.path.exists(self.environment["OUT_DIR"]))
        self.assertEqual(self.checked_out(), "feature")

    def assert_maven_got(self, extra):
        self.assertEqual(self.measured(), ["base", "two"])
        csvs = [os.path.join(self.environment["OUT_DIR"], name) for name in ("before.csv", "after.csv")]
        self.assertEqual([call["arguments"] for call in self.calls()],
                         [FIXED_ARGUMENTS + ["-Druler.perf.csv=" + csv] + extra for csv in csvs])

    # HEAD and what is relative to it, as the second ref

    def test_head_is_the_commit_that_the_script_started_on(self):
        run = self.compare("main", "HEAD")
        self.assertEqual(run.returncode, 0, run.stdout + run.stderr)
        self.assertEqual(self.measured(), ["base", "two"])
        self.assertIn("Comparison: main -> HEAD", run.stdout)
        self.assertEqual(self.row(run), [["EXACT", "100", "150", "+50.0%", "improvement"]])
        self.assertEqual(self.checked_out(), "feature")
        self.assertEqual(self.git("rev-parse", "--abbrev-ref", "@{-1}"), "feature")

    def test_a_revision_relative_to_head_is_read_from_the_start(self):
        run = self.compare("main", "HEAD~1")
        self.assertEqual(run.returncode, 0, run.stdout + run.stderr)
        self.assertEqual(self.measured(), ["base", "one"])

    def test_head_of_a_detached_start(self):
        self.git("checkout", "--quiet", "--detach", "feature~1")
        run = self.compare("main", "HEAD")
        self.assertEqual(run.returncode, 0, run.stdout + run.stderr)
        self.assertEqual(self.measured(), ["base", "one"])
        self.assertEqual(self.checked_out(), "one")

    # two branches, and the branch checked out before as the first ref

    def test_two_branches(self):
        run = self.compare("main", "feature")
        self.assertEqual(run.returncode, 0, run.stdout + run.stderr)
        self.assertEqual(self.measured(), ["base", "two"])
        self.assertIn("Comparison: main -> feature", run.stdout)
        self.assertEqual(self.row(run), [["EXACT", "100", "150", "+50.0%", "improvement"]])
        self.assertIn("Restoring original ref: feature", run.stdout)
        self.assertEqual(self.checked_out(), "feature")

    def test_the_branch_checked_out_before_as_the_first_ref(self):
        run = self.compare("-", "main")
        self.assertEqual(run.returncode, 0, run.stdout + run.stderr)
        self.assertEqual(self.measured(), ["earlier", "base"])
        self.assertEqual(self.checked_out(), "feature")

    # a second ref that the script refuses

    def test_the_branch_checked_out_before_as_the_second_ref_is_refused(self):
        self.assert_refused("-")

    def test_a_reflog_entry_as_the_second_ref_is_refused(self):
        self.assert_refused("HEAD@{1}")

    def test_an_upstream_as_the_second_ref_is_refused(self):
        # It reads no reflog. The script refuses every second ref that holds "@{".
        self.assert_refused("feature@{u}")

    # a failed run, and the arguments for Maven

    def test_a_failed_benchmark_restores_the_starting_branch(self):
        open(os.path.join(self.stub, "call-2-fails"), "w").close()
        run = self.compare("main", "HEAD")
        self.assertEqual(run.returncode, 1, run.stdout + run.stderr)
        self.assertIn("Benchmark run failed for HEAD", run.stdout)
        self.assertEqual(self.measured(), ["base", "two"])
        self.assertEqual(self.checked_out(), "feature")

    def test_maven_gets_no_argument_of_its_own_by_default(self):
        self.assertEqual(self.compare("main", "HEAD").returncode, 0)
        self.assert_maven_got([])

    def test_arguments_after_two_dashes_reach_maven_as_typed(self):
        extra = ["-Druler.perf.only=exact", "-Dname=two words"]
        self.assertEqual(self.compare("main", "HEAD", "--", *extra).returncode, 0)
        self.assert_maven_got(extra)

    def test_one_empty_argument_reaches_maven(self):
        self.assertEqual(self.compare("main", "HEAD", "--", "").returncode, 0)
        self.assert_maven_got([""])


if __name__ == "__main__":
    unittest.main()
