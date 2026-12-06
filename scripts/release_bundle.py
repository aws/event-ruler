#!/usr/bin/env python3
"""Build the release bundle of an event-ruler version from Maven Central.

The bundle is one zip, event-ruler-<version>-bundle.zip, for consumers that
take a release as a single archive. It holds, at its top level:

  event-ruler-<version>.jar, -sources.jar, -javadoc.jar and .pom
      the files Maven Central serves for the version, byte for byte;
  <file>.asc for each of the four
      its detached signature, as Maven Central serves it;
  manifest.json
      {"groupId", "artifactId", "version", "sha256": {<file name>: <hex>}},
      with one sha256 entry for each of the eight files above.

Nothing is built: every file is downloaded from Maven Central, and each of the
four published files is refused unless it matches the .sha256 that Maven
Central serves beside it. Maven Central serves .sha256 files from version
2.0.0 on, so that is the first version a bundle can be made for. The zip is
written with fixed timestamps, a fixed member order and no compression, so
the same version always gives the same bytes.

Usage:
  scripts/release_bundle.py build <version> [--output-dir DIR]
      Write the bundle into DIR (default: the current directory), which is
      created if it is missing.

  scripts/release_bundle.py attach --tag v<version>
      Build the bundle and upload it to the GitHub release of that tag. The
      release must exist. A release that already has its bundle is left
      alone. A bundle whose upload did not finish is replaced.

  scripts/release_bundle.py attach --recent
      Do the same for each of the three newest GitHub releases, drafts
      excluded. A release whose version Maven Central does not serve yet is
      left for a later run, and one whose tag is not v<version> is skipped.

attach runs the GitHub CLI (gh), which reads its token from GH_TOKEN, and
takes the GitHub repository from --repo or GITHUB_REPOSITORY. It never
creates, edits or publishes a release.

Requires: python3 (standard library only); gh for attach.
"""

import argparse
import hashlib
import http.client
import io
import json
import os
import re
import subprocess
import sys
import tempfile
import urllib.error
import urllib.request
import zipfile

GROUP_ID = "software.amazon.event.ruler"
ARTIFACT_ID = "event-ruler"
MAVEN_CENTRAL = "https://repo1.maven.org/maven2"
SUFFIXES = (".jar", "-sources.jar", "-javadoc.jar", ".pom")
# A release version. It becomes part of URLs and file names, so nothing else passes.
VERSION = re.compile(r"[0-9]+\.[0-9]+\.[0-9]+")
SHA256 = re.compile(r"[0-9a-f]{64}")
SIGNATURE_START = b"-----BEGIN PGP SIGNATURE-----"
RECENT_RELEASES = 3
# Every member gets the same date and mode, so the zip does not depend on when or where it is made.
ZIP_DATE = (1980, 1, 1, 0, 0, 0)  # the earliest date a zip member can carry
ZIP_CREATED_ON_UNIX = 3
ZIP_REGULAR_FILE_0644 = 0o100644 << 16


class BundleError(Exception):
    """The bundle cannot be built or attached."""


class NotPublished(BundleError):
    """Maven Central does not serve the jar of the version."""


def published_names(version):
    return ["%s-%s%s" % (ARTIFACT_ID, version, suffix) for suffix in SUFFIXES]


def release_version(tag):
    """The version of a release tag, v<version>; None for any other tag."""
    if tag.startswith("v") and VERSION.fullmatch(tag[1:]):
        return tag[1:]
    return None


def bundle_name(version):
    return "%s-%s-bundle.zip" % (ARTIFACT_ID, version)


def fetch(url, missing=BundleError):
    try:
        with urllib.request.urlopen(url, timeout=60) as response:
            return response.read()
    except urllib.error.HTTPError as error:
        if error.code == 404:
            raise missing("Maven Central does not serve %s" % url) from None
        raise BundleError("%s answered HTTP %d" % (url, error.code)) from None
    except (OSError, http.client.HTTPException) as error:
        raise BundleError("cannot read %s: %s" % (url, error)) from None


def download(version, maven_url):
    """Return {file name: bytes} for the four published files and their signatures."""
    if not VERSION.fullmatch(version):
        raise BundleError("not a release version: %r" % version)
    directory = "/".join([maven_url.rstrip("/"), GROUP_ID.replace(".", "/"), ARTIFACT_ID, version])
    names = published_names(version)
    files = {}
    for name in names:
        # The jar is asked for first: a version without it is not published.
        data = fetch("%s/%s" % (directory, name), NotPublished if name == names[0] else BundleError)
        expected = fetch("%s/%s.sha256" % (directory, name)).decode("ascii", "replace").strip()
        if not SHA256.fullmatch(expected):
            raise BundleError("%s.sha256 is not a SHA-256 value" % name)
        actual = hashlib.sha256(data).hexdigest()
        if actual != expected:
            raise BundleError("%s has sha256 %s, and its .sha256 says %s" % (name, actual, expected))
        signature = fetch("%s/%s.asc" % (directory, name))
        if not signature.startswith(SIGNATURE_START):
            raise BundleError("%s.asc is not an armored PGP signature" % name)
        files[name] = data
        files[name + ".asc"] = signature
    return files


def bundle_bytes(version, files):
    manifest = {
        "groupId": GROUP_ID,
        "artifactId": ARTIFACT_ID,
        "version": version,
        "sha256": {name: hashlib.sha256(data).hexdigest() for name, data in files.items()},
    }
    members = dict(files)
    members["manifest.json"] = (json.dumps(manifest, indent=2, sort_keys=True) + "\n").encode("ascii")
    buffer = io.BytesIO()
    with zipfile.ZipFile(buffer, "w") as bundle:
        for name in sorted(members):
            entry = zipfile.ZipInfo(name, date_time=ZIP_DATE)
            entry.create_system = ZIP_CREATED_ON_UNIX
            entry.external_attr = ZIP_REGULAR_FILE_0644
            entry.compress_type = zipfile.ZIP_STORED
            bundle.writestr(entry, members[name])
    return buffer.getvalue()


def build(version, maven_url, output_dir):
    """Write the bundle of the version into output_dir and return its path."""
    data = bundle_bytes(version, download(version, maven_url))
    os.makedirs(output_dir, exist_ok=True)
    path = os.path.join(output_dir, bundle_name(version))
    with open(path, "wb") as bundle:
        bundle.write(data)
    print("%s  %s" % (hashlib.sha256(data).hexdigest(), path), flush=True)
    return path


def gh(*arguments):
    try:
        result = subprocess.run(("gh",) + arguments, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                                universal_newlines=True)
    except OSError as error:
        raise BundleError("cannot run gh: %s" % error) from None
    if result.returncode != 0:
        raise BundleError("gh %s failed: %s" % (" ".join(arguments), result.stderr.strip()))
    return result.stdout


def attach(tag, repo, maven_url):
    """Upload the bundle to the release of tag, unless the release has it."""
    version = release_version(tag)
    if version is None:
        raise BundleError("not a release tag (v<version>): %r" % tag)
    name = bundle_name(version)
    release = json.loads(gh("release", "view", tag, "--repo", repo, "--json", "assets"))
    assets = [asset for asset in release["assets"] if asset["name"] == name]
    # A failed upload can leave an asset of this name that is not in the uploaded state.
    if assets and assets[0].get("state") == "uploaded":
        print("%s already has %s." % (tag, name), flush=True)
        return
    data = bundle_bytes(version, download(version, maven_url))
    with tempfile.TemporaryDirectory() as directory:
        path = os.path.join(directory, name)
        with open(path, "wb") as bundle:
            bundle.write(data)
        upload = ["release", "upload", tag, path, "--repo", repo]
        if assets:
            print("%s holds an unfinished upload of %s (state: %s). Replacing it."
                  % (tag, name, assets[0].get("state")), flush=True)
            upload.append("--clobber")  # deletes the asset of this name before the upload
        gh(*upload)
    print("Attached %s to %s." % (name, tag), flush=True)


def attach_recent(repo, maven_url):
    """Attach the bundle to each of the newest releases that lacks it."""
    releases = json.loads(gh("release", "list", "--repo", repo, "--exclude-drafts",
                             "--limit", str(RECENT_RELEASES), "--json", "tagName"))
    failed = []
    for release in releases:
        tag = release["tagName"]
        if release_version(tag) is None:
            print("%s is not a release tag (v<version>). Skipped." % tag, flush=True)
            continue
        try:
            attach(tag, repo, maven_url)
        except NotPublished as missing:
            print("%s: %s yet. Nothing to attach." % (tag, missing), flush=True)
        except BundleError as error:
            print("error: %s: %s" % (tag, error), file=sys.stderr, flush=True)
            failed.append(tag)
    if failed:
        raise BundleError("failed for %s" % ", ".join(failed))


def main(arguments=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    commands = parser.add_subparsers(dest="command")
    commands.required = True
    build_parser = commands.add_parser("build", help="write the bundle of a version into a directory")
    build_parser.add_argument("version")
    build_parser.add_argument("--output-dir", default=".")
    attach_parser = commands.add_parser("attach", help="upload the bundle to a GitHub release")
    which = attach_parser.add_mutually_exclusive_group(required=True)
    which.add_argument("--tag", help="the release tag, v<version>")
    which.add_argument("--recent", action="store_true", help="the newest releases that have no bundle yet")
    attach_parser.add_argument("--repo", default=os.environ.get("GITHUB_REPOSITORY"),
                               help="the GitHub repository, OWNER/NAME")
    for command in (build_parser, attach_parser):
        command.add_argument("--maven-url", default=MAVEN_CENTRAL,
                             help="the Maven repository to download from (default: Maven Central)")
    options = parser.parse_args(arguments)
    try:
        if options.command == "build":
            build(options.version, options.maven_url, options.output_dir)
        elif not options.repo:
            parser.error("attach needs --repo or GITHUB_REPOSITORY")
        elif options.recent:
            attach_recent(options.repo, options.maven_url)
        else:
            attach(options.tag, options.repo, options.maven_url)
    except BundleError as error:
        print("error: %s" % error, file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
