#!/usr/bin/env python3
"""Tests for release_bundle.py.

Run: python3 scripts/test_release_bundle.py

Each test runs the script as a program against a Maven repository served from
this process on 127.0.0.1, and against a stand-in for the GitHub CLI that
records its arguments. No test reaches Maven Central or GitHub.
"""

import hashlib
import http.server
import io
import json
import os
import shutil
import socket
import subprocess
import sys
import tempfile
import threading
import unittest
import zipfile

SCRIPT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "release_bundle.py")
DIRECTORY = "/software/amazon/event/ruler/event-ruler/9.8.7/"
SIGNATURE = b"-----BEGIN PGP SIGNATURE-----\n\nsignature of %s\n-----END PGP SIGNATURE-----\n"
PUBLISHED = {
    "event-ruler-9.8.7.jar": b"the jar\n",
    "event-ruler-9.8.7-sources.jar": b"the sources jar\n",
    "event-ruler-9.8.7-javadoc.jar": b"the javadoc jar\n",
    "event-ruler-9.8.7.pom": b"<project/>\n",
}
MEMBERS = [
    "event-ruler-9.8.7-javadoc.jar",
    "event-ruler-9.8.7-javadoc.jar.asc",
    "event-ruler-9.8.7-sources.jar",
    "event-ruler-9.8.7-sources.jar.asc",
    "event-ruler-9.8.7.jar",
    "event-ruler-9.8.7.jar.asc",
    "event-ruler-9.8.7.pom",
    "event-ruler-9.8.7.pom.asc",
    "manifest.json",
]
MANIFEST = """{
  "artifactId": "event-ruler",
  "groupId": "software.amazon.event.ruler",
  "sha256": {
    "event-ruler-9.8.7-javadoc.jar": "ca123d90371bd3f5e6d5f0fdd701238e5836a7e04d1ebc795be087be24bd00f4",
    "event-ruler-9.8.7-javadoc.jar.asc": "058de16fdb7b16138d5f07bb718ad2736195082dba58425a7d4ce6258d5054cd",
    "event-ruler-9.8.7-sources.jar": "d27016c05000db5ad4ca6706d938dd1c432bf040ee4fa1f1e4066ced1cfe46f5",
    "event-ruler-9.8.7-sources.jar.asc": "c0b659b6da0ffa14803df85196e86bfcae71bf2450a6bb1bf3f4b4eca622c25f",
    "event-ruler-9.8.7.jar": "b52596b4f318bd14be6291c3f0966d7b9c54b65eb23ebcb086c9f06db3814e85",
    "event-ruler-9.8.7.jar.asc": "a30bd325b24ec7d60c7eb30a7c1ddc6a380a041e36c75fa560140f4bcf9caaaf",
    "event-ruler-9.8.7.pom": "23c641491ed3afc91ac54bc0a15a9d28fb4de851870b5a4bc0ebb52a41567e53",
    "event-ruler-9.8.7.pom.asc": "95bb6b8cc32de722b2a7cb53b6a11d0cffe11be04315c684137fb46b2937fdf8"
  },
  "version": "9.8.7"
}
"""
BUNDLE_SHA256 = "37e833c6c04456a402fcc6d85268cfec14a47bab6174487cf903694de0ae4a8d"

GH_STUB = """#!%s -E
import json, os, shutil, sys
here = os.path.dirname(os.path.abspath(__file__))
with open(os.path.join(here, "calls"), "a") as calls:
    calls.write(json.dumps(sys.argv[1:]) + "\\n")
command = sys.argv[1:3]
answer = os.path.join(here, "list.json" if command == ["release", "list"] else "view-%%s.json" %% sys.argv[3])
if command in (["release", "list"], ["release", "view"]) and os.path.exists(answer):
    sys.stdout.write(open(answer).read())
elif command in (["release", "list"], ["release", "view"]):
    sys.exit("release not found")
elif command == ["release", "upload"] and not os.path.exists(os.path.join(here, "upload-fails")):
    shutil.copy(sys.argv[4], os.path.join(here, "uploaded-%%s.zip" %% sys.argv[3]))
else:
    sys.exit("HTTP 422: Validation Failed")
"""


class Handler(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        repository = self.server.repository
        repository.requests.append(self.path)
        if self.path in repository.failing:
            self.send_error(500)
            return
        if self.path not in repository.files:
            self.send_error(404)
            return
        body = repository.files[self.path]
        self.send_response(200)
        self.send_header("Content-Length", str(len(body) + (10 if self.path in repository.truncated else 0)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *arguments):
        pass


class MavenRepository:
    """A Maven repository on 127.0.0.1 that serves event-ruler 9.8.7."""

    def __init__(self):
        self.files = {}
        for name, data in PUBLISHED.items():
            self.files[DIRECTORY + name] = data
            self.files[DIRECTORY + name + ".sha256"] = hashlib.sha256(data).hexdigest().encode("ascii")
            self.files[DIRECTORY + name + ".asc"] = SIGNATURE % name.encode("ascii")
        self.failing = set()
        self.truncated = set()
        self.requests = []
        self.server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.server.daemon_threads = True
        self.server.repository = self
        self.url = "http://127.0.0.1:%d" % self.server.server_address[1]
        threading.Thread(target=self.server.serve_forever, kwargs={"poll_interval": 0.05}, daemon=True).start()

    def close(self):
        self.server.shutdown()
        self.server.server_close()


class ReleaseBundleTest(unittest.TestCase):
    maxDiff = None

    def setUp(self):
        self.maven = MavenRepository()
        self.addCleanup(self.maven.close)
        self.directory = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.directory)
        self.output = os.path.join(self.directory, "output")
        os.mkdir(self.output)
        # The only gh a test can reach is the stand-in: PATH holds its directory and nothing else.
        self.stub = os.path.join(self.directory, "bin")
        os.mkdir(self.stub)
        with open(os.path.join(self.stub, "gh"), "w") as stub:
            stub.write(GH_STUB % sys.executable)
        os.chmod(os.path.join(self.stub, "gh"), 0o755)
        self.assertEqual(shutil.which("gh", path=self.stub), os.path.join(self.stub, "gh"))
        self.environment = {"PATH": self.stub, "NO_COLOR": "1"}

    def run_script(self, *arguments):
        return subprocess.run([sys.executable, "-E", SCRIPT] + list(arguments), env=self.environment,
                              stdout=subprocess.PIPE, stderr=subprocess.PIPE, universal_newlines=True, timeout=60)

    def build(self, version="9.8.7", output=None):
        return self.run_script("build", version, "--output-dir", output or self.output,
                               "--maven-url", self.maven.url)

    def attach(self, *arguments):
        return self.run_script("attach", "--maven-url", self.maven.url, *arguments)

    def release(self, tag, *assets):
        """Give the stand-in a release of that tag; an asset is a name or a whole asset object."""
        with open(os.path.join(self.stub, "view-%s.json" % tag), "w") as view:
            json.dump({"assets": [asset if isinstance(asset, dict) else {"name": asset, "state": "uploaded"}
                                  for asset in assets]}, view)

    def recent(self, *tags):
        with open(os.path.join(self.stub, "list.json"), "w") as listing:
            json.dump([{"tagName": tag} for tag in tags], listing)

    def forget_gh_calls(self):
        calls = os.path.join(self.stub, "calls")
        if os.path.exists(calls):
            os.remove(calls)

    def gh_calls(self):
        path = os.path.join(self.stub, "calls")
        if not os.path.exists(path):
            return []
        with open(path) as calls:
            return [json.loads(line) for line in calls]

    def uploads(self):
        """What reached `gh release upload`: {tag: (the arguments after the file, the file's sha256)}."""
        uploads = {}
        for call in self.gh_calls():
            if call[:2] == ["release", "upload"]:
                self.assertEqual(os.path.basename(call[3]), "event-ruler-%s-bundle.zip" % call[2][1:])
                with open(os.path.join(self.stub, "uploaded-%s.zip" % call[2]), "rb") as bundle:
                    uploads[call[2]] = (call[4:], hashlib.sha256(bundle.read()).hexdigest())
        return uploads

    def assert_refused(self, result, message, status=1):
        self.assertEqual((result.returncode, result.stdout), (status, ""), result.stderr)
        self.assertIn(message, result.stderr)
        self.assertNotIn("Traceback", result.stderr)
        self.assertEqual(os.listdir(self.output), [])
        self.assertEqual(self.uploads(), {})

    # build

    def test_build_writes_the_published_files_their_signatures_and_a_manifest(self):
        result = self.build()
        self.assertEqual((result.returncode, result.stderr), (0, ""))
        path = os.path.join(self.output, "event-ruler-9.8.7-bundle.zip")
        self.assertEqual(os.listdir(self.output), ["event-ruler-9.8.7-bundle.zip"])
        with open(path, "rb") as bundle:
            data = bundle.read()
        self.assertEqual(result.stdout, "%s  %s\n" % (hashlib.sha256(data).hexdigest(), path))
        with zipfile.ZipFile(io.BytesIO(data)) as bundle:
            self.assertEqual(bundle.namelist(), MEMBERS)
            for name, published in PUBLISHED.items():
                self.assertEqual(bundle.read(name), published)
                self.assertEqual(bundle.read(name + ".asc"), SIGNATURE % name.encode("ascii"))
            self.assertEqual(bundle.read("manifest.json").decode("ascii"), MANIFEST)
            for member in bundle.infolist():
                self.assertEqual((member.compress_type, member.date_time, member.external_attr >> 16),
                                 (zipfile.ZIP_STORED, (1980, 1, 1, 0, 0, 0), 0o100644), member.filename)

    def test_build_gives_the_same_bytes_every_time(self):
        other = os.path.join(self.directory, "other")
        os.mkdir(other)
        self.assertEqual((self.build().returncode, self.build(output=other).returncode), (0, 0))
        digests = []
        for directory in (self.output, other):
            with open(os.path.join(directory, "event-ruler-9.8.7-bundle.zip"), "rb") as bundle:
                digests.append(hashlib.sha256(bundle.read()).hexdigest())
        self.assertEqual(digests, [BUNDLE_SHA256, BUNDLE_SHA256])

    def test_build_creates_the_output_directory(self):
        output = os.path.join(self.directory, "new", "directory")
        self.assertEqual(self.build(output=output).returncode, 0)
        self.assertEqual(os.listdir(output), ["event-ruler-9.8.7-bundle.zip"])

    def test_build_accepts_a_sha256_file_that_ends_in_a_newline(self):
        self.maven.files[DIRECTORY + "event-ruler-9.8.7.jar.sha256"] += b"\n"
        self.assertEqual(self.build().returncode, 0)

    def test_build_refuses_a_version_that_is_not_a_release_version(self):
        for version in ("9.8", "v9.8.7", "9.8.7/../9.8.7", "9.8.7 ", "9.8.7\n", "9.8.7-rc.1", "9.8.7-", ""):
            with self.subTest(version=version):
                self.assert_refused(self.build(version), "not a release version")
        self.assertEqual(self.maven.requests, [])

    def test_build_refuses_a_file_the_repository_does_not_serve(self):
        for name in ("event-ruler-9.8.7.jar", "event-ruler-9.8.7.jar.sha256", "event-ruler-9.8.7.pom",
                     "event-ruler-9.8.7-javadoc.jar.asc"):
            with self.subTest(missing=name):
                saved = self.maven.files.pop(DIRECTORY + name)
                try:
                    self.assert_refused(self.build(), "Maven Central does not serve %s%s%s\n"
                                        % (self.maven.url, DIRECTORY, name))
                finally:
                    self.maven.files[DIRECTORY + name] = saved

    def test_build_refuses_a_file_that_does_not_match_its_sha256(self):
        for name in PUBLISHED:
            with self.subTest(changed=name):
                saved = self.maven.files[DIRECTORY + name]
                self.maven.files[DIRECTORY + name] = saved + b"changed"
                try:
                    self.assert_refused(self.build(), "%s has sha256" % name)
                finally:
                    self.maven.files[DIRECTORY + name] = saved

    def test_build_refuses_a_sha256_file_that_holds_no_sha256(self):
        self.maven.files[DIRECTORY + "event-ruler-9.8.7.jar.sha256"] = b"<html>not found</html>"
        self.assert_refused(self.build(), "event-ruler-9.8.7.jar.sha256 is not a SHA-256 value")

    def test_build_refuses_a_sha256_file_that_is_not_text(self):
        self.maven.files[DIRECTORY + "event-ruler-9.8.7.jar.sha256"] = b"\xff\xfe" + b"0" * 62
        self.assert_refused(self.build(), "event-ruler-9.8.7.jar.sha256 is not a SHA-256 value")

    def test_build_refuses_a_signature_file_that_holds_no_signature(self):
        self.maven.files[DIRECTORY + "event-ruler-9.8.7.pom.asc"] = b"<html>not found</html>"
        self.assert_refused(self.build(), "event-ruler-9.8.7.pom.asc is not an armored PGP signature")

    def test_build_refuses_when_the_repository_fails(self):
        self.maven.failing.add(DIRECTORY + "event-ruler-9.8.7-sources.jar")
        self.assert_refused(self.build(), "event-ruler-9.8.7-sources.jar answered HTTP 500")

    def test_build_refuses_a_download_that_ends_early(self):
        self.maven.truncated.add(DIRECTORY + "event-ruler-9.8.7.jar.asc")
        self.assert_refused(self.build(), "cannot read %s%sevent-ruler-9.8.7.jar.asc" % (self.maven.url, DIRECTORY))

    def test_build_refuses_when_the_repository_cannot_be_reached(self):
        # A bound socket that does not listen refuses connections, and no other program can take its port.
        unreachable = socket.socket()
        self.addCleanup(unreachable.close)
        unreachable.bind(("127.0.0.1", 0))
        url = "http://127.0.0.1:%d" % unreachable.getsockname()[1]
        result = self.run_script("build", "9.8.7", "--output-dir", self.output, "--maven-url", url)
        self.assert_refused(result, "cannot read %s%sevent-ruler-9.8.7.jar" % (url, DIRECTORY))

    # attach --recent

    def test_recent_uploads_the_bundle_to_each_release_that_lacks_it(self):
        self.recent("v9.8.8", "v9.8.7", "v9.8.6")
        self.release("v9.8.8")
        self.release("v9.8.7", "notes.txt")
        self.release("v9.8.6", "event-ruler-9.8.6-bundle.zip")
        result = self.attach("--recent", "--repo", "aws/event-ruler")
        self.assertEqual((result.returncode, result.stderr), (0, ""))
        self.assertEqual(result.stdout.splitlines(), [
            "v9.8.8: Maven Central does not serve %s/software/amazon/event/ruler/event-ruler/9.8.8/"
            "event-ruler-9.8.8.jar yet. Nothing to attach." % self.maven.url,
            "Attached event-ruler-9.8.7-bundle.zip to v9.8.7.",
            "v9.8.6 already has event-ruler-9.8.6-bundle.zip.",
        ])
        calls = self.gh_calls()
        self.assertEqual([call[:3] for call in calls], [
            ["release", "list", "--repo"], ["release", "view", "v9.8.8"], ["release", "view", "v9.8.7"],
            ["release", "upload", "v9.8.7"], ["release", "view", "v9.8.6"]])
        self.assertEqual(calls[0], ["release", "list", "--repo", "aws/event-ruler", "--exclude-drafts",
                                    "--limit", "3", "--json", "tagName"])
        self.assertEqual(calls[2], ["release", "view", "v9.8.7", "--repo", "aws/event-ruler", "--json", "assets"])
        self.assertEqual(self.uploads(), {"v9.8.7": (["--repo", "aws/event-ruler"], BUNDLE_SHA256)})

    def test_recent_reads_nothing_from_maven_for_a_release_that_has_its_bundle(self):
        self.recent("v9.8.7")
        self.release("v9.8.7", "event-ruler-9.8.7-bundle.zip")
        result = self.attach("--recent", "--repo", "aws/event-ruler")
        self.assertEqual((result.returncode, result.stdout, result.stderr),
                         (0, "v9.8.7 already has event-ruler-9.8.7-bundle.zip.\n", ""))
        self.assertEqual(self.maven.requests, [])
        self.assertEqual(self.uploads(), {})

    def test_recent_replaces_a_bundle_whose_upload_did_not_finish(self):
        self.recent("v9.8.7")
        for state in ("starter", "open"):
            with self.subTest(state=state):
                self.forget_gh_calls()
                self.release("v9.8.7", {"name": "event-ruler-9.8.7-bundle.zip", "state": state})
                result = self.attach("--recent", "--repo", "aws/event-ruler")
                self.assertEqual((result.returncode, result.stdout, result.stderr), (
                    0, "v9.8.7 holds an unfinished upload of event-ruler-9.8.7-bundle.zip (state: %s). Replacing it.\n"
                    "Attached event-ruler-9.8.7-bundle.zip to v9.8.7.\n" % state, ""))
                self.assertEqual(self.uploads(),
                                 {"v9.8.7": (["--repo", "aws/event-ruler", "--clobber"], BUNDLE_SHA256)})

    def test_recent_goes_on_after_a_release_it_cannot_serve_and_then_fails(self):
        self.recent("v9.8.6", "v9.8.7")
        self.release("v9.8.6")
        self.release("v9.8.7")
        jar = "/software/amazon/event/ruler/event-ruler/9.8.6/event-ruler-9.8.6.jar"
        self.maven.files[jar] = b"a jar with no .sha256 beside it\n"
        result = self.attach("--recent", "--repo", "aws/event-ruler")
        self.assertEqual((result.returncode, result.stdout), (1, "Attached event-ruler-9.8.7-bundle.zip to v9.8.7.\n"))
        self.assertEqual(result.stderr, "error: v9.8.6: Maven Central does not serve %s%s.sha256\n"
                                        "error: failed for v9.8.6\n" % (self.maven.url, jar))
        self.assertEqual(self.uploads(), {"v9.8.7": (["--repo", "aws/event-ruler"], BUNDLE_SHA256)})

    def test_recent_skips_a_release_whose_tag_is_not_a_release_tag(self):
        self.recent("v9.9.0-rc.1", "nightly", "v9.8.7")
        self.release("v9.8.7")
        result = self.attach("--recent", "--repo", "aws/event-ruler")
        self.assertEqual((result.returncode, result.stderr), (0, ""))
        self.assertEqual(result.stdout, "v9.9.0-rc.1 is not a release tag (v<version>). Skipped.\n"
                                        "nightly is not a release tag (v<version>). Skipped.\n"
                                        "Attached event-ruler-9.8.7-bundle.zip to v9.8.7.\n")
        self.assertEqual([call[:3] for call in self.gh_calls()], [
            ["release", "list", "--repo"], ["release", "view", "v9.8.7"], ["release", "upload", "v9.8.7"]])

    def test_recent_fails_when_the_releases_cannot_be_listed(self):
        self.assert_refused(self.attach("--recent", "--repo", "aws/event-ruler"), "release not found")

    def test_recent_fails_for_a_published_version_that_lacks_a_file(self):
        self.recent("v9.8.7")
        self.release("v9.8.7")
        for path in sorted(set(self.maven.files) - {DIRECTORY + "event-ruler-9.8.7.jar"}):
            with self.subTest(missing=path):
                saved = self.maven.files.pop(path)
                try:
                    self.assert_refused(self.attach("--recent", "--repo", "aws/event-ruler"),
                                        "error: v9.8.7: Maven Central does not serve %s%s\n" % (self.maven.url, path))
                finally:
                    self.maven.files[path] = saved

    def test_recent_uploads_nothing_when_a_file_does_not_match_its_sha256(self):
        self.recent("v9.8.7")
        self.release("v9.8.7")
        self.maven.files[DIRECTORY + "event-ruler-9.8.7.jar"] += b"changed"
        self.assert_refused(self.attach("--recent", "--repo", "aws/event-ruler"), "event-ruler-9.8.7.jar has sha256")

    def test_recent_fails_when_the_upload_fails(self):
        self.recent("v9.8.7")
        self.release("v9.8.7")
        open(os.path.join(self.stub, "upload-fails"), "w").close()
        result = self.attach("--recent", "--repo", "aws/event-ruler")
        self.assertEqual((result.returncode, result.stdout), (1, ""))
        self.assertIn("HTTP 422", result.stderr)

    def test_recent_says_what_it_replaces_before_an_upload_that_fails(self):
        self.recent("v9.8.7")
        self.release("v9.8.7", {"name": "event-ruler-9.8.7-bundle.zip", "state": "starter"})
        open(os.path.join(self.stub, "upload-fails"), "w").close()
        result = self.attach("--recent", "--repo", "aws/event-ruler")
        self.assertEqual((result.returncode, result.stdout), (
            1, "v9.8.7 holds an unfinished upload of event-ruler-9.8.7-bundle.zip (state: starter). Replacing it.\n"))
        self.assertIn("HTTP 422", result.stderr)

    # attach --tag

    def test_tag_uploads_the_bundle_to_a_release_that_has_none(self):
        self.release("v9.8.7")
        result = self.attach("--tag", "v9.8.7", "--repo", "aws/event-ruler")
        self.assertEqual((result.returncode, result.stdout, result.stderr),
                         (0, "Attached event-ruler-9.8.7-bundle.zip to v9.8.7.\n", ""))
        self.assertEqual(self.gh_calls()[0], ["release", "view", "v9.8.7", "--repo", "aws/event-ruler", "--json", "assets"])
        self.assertEqual(len(self.gh_calls()), 2)
        self.assertEqual(self.uploads(), {"v9.8.7": (["--repo", "aws/event-ruler"], BUNDLE_SHA256)})

    def test_tag_leaves_a_release_that_has_its_bundle(self):
        self.release("v9.8.7", "event-ruler-9.8.7-bundle.zip")
        result = self.attach("--tag", "v9.8.7", "--repo", "aws/event-ruler")
        self.assertEqual((result.returncode, result.stdout, result.stderr),
                         (0, "v9.8.7 already has event-ruler-9.8.7-bundle.zip.\n", ""))
        self.assertEqual(len(self.gh_calls()), 1)
        self.assertEqual(self.maven.requests, [])

    def test_tag_replaces_a_bundle_whose_upload_did_not_finish(self):
        self.release("v9.8.7", {"name": "event-ruler-9.8.7-bundle.zip", "state": "starter"})
        result = self.attach("--tag", "v9.8.7", "--repo", "aws/event-ruler")
        self.assertEqual((result.returncode, result.stdout, result.stderr), (
            0, "v9.8.7 holds an unfinished upload of event-ruler-9.8.7-bundle.zip (state: starter). Replacing it.\n"
            "Attached event-ruler-9.8.7-bundle.zip to v9.8.7.\n", ""))
        self.assertEqual(self.uploads(), {"v9.8.7": (["--repo", "aws/event-ruler", "--clobber"], BUNDLE_SHA256)})

    def test_tag_says_nothing_of_replacing_when_the_download_fails(self):
        self.release("v9.8.7", {"name": "event-ruler-9.8.7-bundle.zip", "state": "starter"})
        del self.maven.files[DIRECTORY + "event-ruler-9.8.7.pom"]
        self.assert_refused(self.attach("--tag", "v9.8.7", "--repo", "aws/event-ruler"),
                            "error: Maven Central does not serve %s%sevent-ruler-9.8.7.pom\n"
                            % (self.maven.url, DIRECTORY))
        self.assertEqual(len(self.gh_calls()), 1)

    def test_tag_refuses_a_release_that_does_not_exist(self):
        self.assert_refused(self.attach("--tag", "v9.8.7", "--repo", "aws/event-ruler"), "release not found")
        self.assertEqual(len(self.gh_calls()), 1)
        self.assertEqual(self.maven.requests, [])

    def test_tag_refuses_a_version_the_repository_does_not_serve(self):
        self.release("v9.8.8")
        self.assert_refused(self.attach("--tag", "v9.8.8", "--repo", "aws/event-ruler"),
                            "error: Maven Central does not serve %s/software/amazon/event/ruler/event-ruler/9.8.8/"
                            "event-ruler-9.8.8.jar\n" % self.maven.url)
        self.assertEqual(len(self.gh_calls()), 1)

    def test_tag_refuses_a_tag_that_is_not_a_release_tag(self):
        for tag in ("9.8.7", "x9.8.7", "19.8.7", "v9.8", "v9.8.7;id", "v9.8.7-rc.1", "v9.8.7\n", ""):
            with self.subTest(tag=tag):
                self.assert_refused(self.attach("--tag", tag, "--repo", "aws/event-ruler"), "not a release tag")
        self.assertEqual(self.gh_calls(), [])

    # the GitHub repository, and gh

    def test_attach_takes_the_github_repository_from_the_environment(self):
        self.recent()
        self.environment["GITHUB_REPOSITORY"] = "someone/a-fork"
        self.assertEqual(self.attach("--recent").returncode, 0)
        self.assertEqual(self.gh_calls()[0][:4], ["release", "list", "--repo", "someone/a-fork"])

    def test_attach_prefers_the_repo_option_to_the_environment(self):
        self.recent()
        self.environment["GITHUB_REPOSITORY"] = "someone/a-fork"
        self.assertEqual(self.attach("--recent", "--repo", "aws/event-ruler").returncode, 0)
        self.assertEqual(self.gh_calls()[0][:4], ["release", "list", "--repo", "aws/event-ruler"])

    def test_attach_refuses_to_guess_the_github_repository(self):
        self.assert_refused(self.attach("--recent"), "attach needs --repo or GITHUB_REPOSITORY", status=2)
        self.assertEqual(self.gh_calls(), [])

    def test_attach_fails_when_gh_cannot_be_run(self):
        os.remove(os.path.join(self.stub, "gh"))
        self.assert_refused(self.attach("--recent", "--repo", "aws/event-ruler"), "cannot run gh")


if __name__ == "__main__":
    unittest.main()
