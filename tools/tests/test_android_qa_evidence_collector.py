"""Generated fake metadata/byte snapshots only; never runs SDK or opens actual files."""
import copy
import hashlib
import json
import unittest

from tools.collect_android_qa_evidence import collect_and_validate
from tools.validate_android_qa_receipt import MAX_JSON


COMMIT = "e" * 40
SIGNER = "b" * 64
INPUT = "d" * 64
START = "2026-01-01T10:00:00Z"
END = "2026-01-01T10:01:00Z"
FRESH = "2026-01-01T10:00:30Z"
STALE = "2026-01-01T09:59:59Z"
APP_TASK = ":app:testPrimaryDebugUnitTest"
CORE_TASK = ":propagation-contract:test"
OPTIONAL_TASK = ":fixture-optional:test"
CANONICAL = "canonical-app"
ISOLATED = "isolated-app"
ISOLATED_TEST = "isolated-test"
ARTIFACT_IDS = (CANONICAL, ISOLATED, ISOLATED_TEST)
PKG = {
    CANONICAL: "horizon.observatory.v2.debug",
    ISOLATED: "horizon.observatory.v2.debug.navlab",
    ISOLATED_TEST: "horizon.observatory.v2.debug.navlab.test",
}
RUNNER = "androidx.test.runner.AndroidJUnitRunner"
NAMESPACE = "http://schemas.android.com/apk/res/android"


def sha(data):
    return hashlib.sha256(data).hexdigest()


def counts(tests=0, passed=0, failures=0, errors=0, skipped=0):
    return {"tests": tests, "passed": passed, "failures": failures,
            "errors": errors, "skipped": skipped}


def xml_fixture(classname, failed=False):
    return (
        '<testsuite name="%s" tests="2" failures="%d" errors="0" skipped="0">'
        '<testcase name="first" classname="%s"/>'
        '<testcase name="second" classname="%s">%s</testcase></testsuite>'
        % (classname, int(failed), classname, classname,
           '<failure message="invented assertion"/>' if failed else "")
    ).encode("ascii")


def manifest_text(artifact_id, target=None, process=False):
    lines = [
        "N: android=" + NAMESPACE,
        "  E: manifest (line=2)",
        '    A: package="%s" (Raw: "%s")' % (PKG[artifact_id], PKG[artifact_id]),
        "    E: application (line=3)",
    ]
    if process:
        lines.append('      A: %s:process(0x01010011)=":fixture" (Raw: ":fixture")' % NAMESPACE)
    if artifact_id == ISOLATED_TEST:
        actual = target or PKG[ISOLATED]
        lines.extend([
            "    E: instrumentation (line=4)",
            '      A: %s:name(0x01010003)="%s" (Raw: "%s")' % (NAMESPACE, RUNNER, RUNNER),
            '      A: %s:targetPackage(0x01010021)="%s" (Raw: "%s")' % (NAMESPACE, actual, actual),
        ])
    return "\n".join(lines) + "\n"


class FakeArtifactSource:
    """One mutable scratch slot simulates later variant overwriting the same output path."""
    def __init__(self):
        self.payloads = {artifact_id: ("invented " + artifact_id).encode("ascii")
                         for artifact_id in ARTIFACT_IDS}
        self.scratch = bytearray()
        self.calls = []

    def read_artifact(self, artifact_id):
        self.calls.append(artifact_id)
        self.scratch[:] = self.payloads[artifact_id]
        return self.scratch


class FakeSdkInspector:
    def __init__(self):
        self.calls = []
        self.overrides = {}

    def inspect(self, artifact_id, snapshot):
        if type(snapshot) is not bytes:
            raise AssertionError("Inspector must receive immutable snapshot bytes")
        self.calls.append((artifact_id, snapshot))
        metadata = {
            "snapshotSha256": sha(snapshot),
            "badgingExit": 0,
            "badging": "package: name='%s' versionCode='1'\n" % PKG[artifact_id],
            "signatureExit": 0,
            "signature": "Signer #1 certificate SHA-256 digest: %s\n" % SIGNER,
            "manifestExit": 0, "manifest": manifest_text(artifact_id),
        }
        metadata.update(self.overrides.get(artifact_id, {}))
        return metadata


def observed_xml(file_id, data, timestamp=FRESH):
    return {"fileId": file_id, "bytes": data, "lastWriteUtc": timestamp}


def task(outcome, xml=None, variant="canonical", input_sha=INPUT):
    return {"variant": variant, "outcome": outcome, "inputSha256": input_sha,
            "xml": xml if xml is not None else []}


class FakeTaskSource:
    def __init__(self):
        self.observations = {
            APP_TASK: task("EXECUTED", [observed_xml("app.xml", xml_fixture("fixture.AppTest"))]),
            CORE_TASK: task("EXECUTED", [observed_xml("core.xml", xml_fixture("fixture.CoreTest"))]),
            OPTIONAL_TASK: task("NO_SOURCE"),
        }
        self.calls = []

    def read_task(self, task_id):
        self.calls.append(task_id)
        return copy.deepcopy(self.observations.get(task_id))


def fixture():
    # Trusted input identity is supplied externally, never inferred from observed tasks.
    plan = {
        "checkoutSha": COMMIT, "startUtc": START, "endUtc": END,
        "tasks": {
            APP_TASK: {"variant": "canonical", "allowNoSource": False, "inputSha256": INPUT},
            CORE_TASK: {"variant": "canonical", "allowNoSource": False, "inputSha256": INPUT},
            OPTIONAL_TASK: {"variant": "canonical", "allowNoSource": True, "inputSha256": INPUT},
        },
    }
    return plan, FakeArtifactSource(), FakeSdkInspector(), FakeTaskSource()


def prior_core():
    data = xml_fixture("fixture.CoreTest")
    return {
        "tasks": {
            CORE_TASK: {
                "taskId": CORE_TASK, "variant": "canonical", "checkoutSha": COMMIT,
                "inputSha256": INPUT, "gateStatus": "PASS",
                "xml": [{"fileId": "prior-core.xml", "sha256": sha(data)}],
                "counts": counts(2, 2),
            }
        },
        "xmlBytes": {"prior-core.xml": data},
    }


class AndroidQaEvidenceCollectorTest(unittest.TestCase):
    def collect(self, plan, artifacts, sdk, tasks, prior=None):
        return collect_and_validate(plan, artifacts.read_artifact, sdk.inspect,
                                    tasks.read_task, prior or {"tasks": {}, "xmlBytes": {}})

    def rejected(self, result, code, status="FAIL"):
        self.assertEqual(status, result["validation"]["gateStatus"])
        self.assertIn(code, result["validation"]["errors"])
        self.assertFalse(result["validation"]["deviceQualified"])

    def test_bound_fake_snapshots_and_sdk_observations_produce_pass(self):
        plan, files, sdk, tasks = fixture()
        result = self.collect(plan, files, sdk, tasks)
        self.assertEqual("PASS", result["validation"]["gateStatus"])
        self.assertEqual([], result["collectionIssues"])
        self.assertEqual([], result["validation"]["errors"])
        self.assertEqual(COMMIT, result["receipt"]["checkoutSha"])
        self.assertEqual(list(ARTIFACT_IDS), files.calls)
        self.assertEqual([(key, files.payloads[key]) for key in ARTIFACT_IDS], sdk.calls)
        self.assertEqual(files.payloads[ISOLATED_TEST], bytes(files.scratch))
        # Canonical stayed immutable despite the subsequent two overwrites of the fake slot.
        self.assertEqual(files.payloads[CANONICAL], sdk.calls[0][1])
        self.assertEqual(set(ARTIFACT_IDS), set(result["validation"]["verifiedArtifacts"]))
        self.assertEqual({key: sha(value) for key, value in files.payloads.items()},
                         {item["artifactId"]: item["sha256"] for item in result["receipt"]["artifacts"]})
        self.assertEqual(counts(4, 4), result["validation"]["counts"]["fresh"])
        self.assertEqual(counts(), result["validation"]["counts"]["reused"])
        self.assertEqual(set(plan["tasks"]), set(tasks.calls))
        self.assertEqual(result, self.collect(*fixture()))
        self.assertFalse(result["validation"]["deviceQualified"])

    def test_missing_or_ambiguous_sdk_metadata_fails_closed(self):
        for overrides, code, status in (
            ({"badging": ""}, "SDK_OUTPUT_MISSING", "INCOMPLETE"),
            ({"badging": "package: name='fixture.one'\npackage: name='fixture.two'\n"},
             "SDK_OUTPUT_AMBIGUOUS", "FAIL"),
            ({"signatureExit": 1}, "SDK_VERIFY_FAILED", "FAIL"),
            ({"signature": "Signer #1 certificate SHA-256 digest: not-a-digest\n"},
             "SDK_OUTPUT_AMBIGUOUS", "FAIL"),
            ({"signature": "Signer #1 certificate SHA-256 digest: %s\nSigner #2 certificate SHA-256 digest: %s\n" % (SIGNER, SIGNER)},
             "SDK_OUTPUT_AMBIGUOUS", "FAIL"),
            ({"manifest": "  E: manifest (line=2)\n"}, "SDK_OUTPUT_MISSING", "INCOMPLETE"),
            ({"manifestExit": 1}, "SDK_VERIFY_FAILED", "FAIL"),
        ):
            with self.subTest(overrides=overrides):
                plan, files, sdk, tasks = fixture()
                sdk.overrides[ISOLATED_TEST] = overrides
                result = self.collect(plan, files, sdk, tasks)
                self.rejected(result, code, status)
                self.assertIn(code, result["collectionIssues"])
                self.assertIn(CANONICAL, result["validation"]["verifiedArtifacts"])
                self.assertNotIn(ISOLATED_TEST, result["validation"]["verifiedArtifacts"])

    def test_wrong_package_target_or_explicit_process_rejected(self):
        for overrides, code in (
            ({"badging": "package: name='fixture.wrong'\n"}, "SDK_METADATA_CONFLICT"),
            ({"badging": "package: name='fixture.wrong'\n",
              "manifest": manifest_text(ISOLATED_TEST).replace(PKG[ISOLATED_TEST], "fixture.wrong")},
             "ARTIFACT_PACKAGE"),
            ({"manifest": manifest_text(ISOLATED_TEST, target=PKG[CANONICAL])}, "MANIFEST_IDENTITY"),
            ({"manifest": manifest_text(ISOLATED_TEST, process=True)}, "MANIFEST_IDENTITY"),
        ):
            with self.subTest(overrides=overrides):
                plan, files, sdk, tasks = fixture()
                sdk.overrides[ISOLATED_TEST] = overrides
                result = self.collect(plan, files, sdk, tasks)
                self.rejected(result, code)
                self.assertNotIn(ISOLATED_TEST, result["validation"]["verifiedArtifacts"])
                self.assertIn(CANONICAL, result["validation"]["verifiedArtifacts"])

    def test_inspector_snapshot_digest_mismatch_and_changed_bytes_unbound(self):
        plan, files, sdk, tasks = fixture()
        previous = sha(files.payloads[ISOLATED])
        files.payloads[ISOLATED] = b"invented changed isolated bytes"
        sdk.overrides[ISOLATED] = {"snapshotSha256": previous}
        result = self.collect(plan, files, sdk, tasks)
        self.rejected(result, "SNAPSHOT_UNBOUND")
        self.assertIn("SNAPSHOT_UNBOUND", result["collectionIssues"])
        self.assertNotIn(ISOLATED, result["validation"]["verifiedArtifacts"])
        self.assertNotIn(ISOLATED_TEST, result["validation"]["verifiedArtifacts"])
        self.assertIn(CANONICAL, result["validation"]["verifiedArtifacts"])

    def test_fresh_task_evidence_uses_observed_xml_timestamp_not_read_time(self):
        plan, files, sdk, tasks = fixture()
        tasks.observations[APP_TASK]["xml"][0]["lastWriteUtc"] = STALE
        result = self.collect(plan, files, sdk, tasks)
        self.rejected(result, "XML_STALE")
        record = next(item for item in result["receipt"]["tasks"] if item["taskId"] == APP_TASK)
        self.assertEqual(STALE, record["xml"][0]["lastWriteUtc"])
        self.assertEqual(counts(2, 2), result["validation"]["counts"]["fresh"])
        plan, files, sdk, tasks = fixture()
        tasks.observations[APP_TASK]["xml"][0]["bytes"] = None
        result = self.collect(plan, files, sdk, tasks)
        self.rejected(result, "TASK_XML_BYTES_MISSING", "INCOMPLETE")
        self.assertEqual(counts(), result["validation"]["tasks"][APP_TASK]["counts"])
        self.assertEqual(counts(2, 2), result["validation"]["counts"]["fresh"])
        plan, files, sdk, tasks = fixture()
        tasks.observations[CORE_TASK]["inputSha256"] = "f" * 64
        result = self.collect(plan, files, sdk, tasks)
        self.rejected(result, "TASK_INPUT_UNBOUND")
        self.assertEqual(counts(2, 2), result["validation"]["counts"]["fresh"])
        plan, files, sdk, tasks = fixture()
        tasks.observations[CORE_TASK]["variant"] = "isolated"
        result = self.collect(plan, files, sdk, tasks)
        self.rejected(result, "TASK_VARIANT_UNBOUND")
        self.assertEqual(counts(2, 2), result["validation"]["counts"]["fresh"])

    def test_cached_task_requires_trusted_prior_exact_input_binding_no_source_allowlist(self):
        plan, files, sdk, tasks = fixture()
        tasks.observations[CORE_TASK] = task("UP_TO_DATE")
        result = self.collect(plan, files, sdk, tasks, prior_core())
        self.assertEqual("PASS", result["validation"]["gateStatus"])
        self.assertEqual(counts(2, 2), result["validation"]["counts"]["fresh"])
        self.assertEqual(counts(2, 2), result["validation"]["counts"]["reused"])
        self.assertEqual("UP_TO_DATE", result["validation"]["tasks"][CORE_TASK]["outcome"])
        self.assertEqual("NO_SOURCE", result["validation"]["tasks"][OPTIONAL_TASK]["outcome"])
        self.assertEqual(counts(), result["validation"]["tasks"][OPTIONAL_TASK]["counts"])
        plan, files, sdk, tasks = fixture()
        tasks.observations[CORE_TASK] = task("UP_TO_DATE")
        self.rejected(self.collect(plan, files, sdk, tasks), "TASK_REUSE_UNBOUND", "INCOMPLETE")
        plan, files, sdk, tasks = fixture()
        tasks.observations[CORE_TASK] = task("UP_TO_DATE")
        prior = prior_core()
        prior["tasks"][CORE_TASK]["inputSha256"] = "f" * 64
        self.rejected(self.collect(plan, files, sdk, tasks, prior), "TASK_REUSE_UNBOUND", "INCOMPLETE")
        plan, files, sdk, tasks = fixture()
        tasks.observations[CORE_TASK] = task("NO_SOURCE")
        self.rejected(self.collect(plan, files, sdk, tasks), "TASK_NO_SOURCE_NOT_ALLOWED")
        plan, files, sdk, tasks = fixture()
        tasks.observations[CORE_TASK] = task("NOT_RUN")
        self.rejected(self.collect(plan, files, sdk, tasks), "TASK_REQUIRED_NOT_RUN", "INCOMPLETE")

    def test_collect_failure_preserves_earlier_verified_artifacts_and_known_test_failure(self):
        plan, files, sdk, tasks = fixture()
        sdk.overrides[ISOLATED_TEST] = {"badging": ""}
        tasks.observations[APP_TASK] = task("EXECUTED", [
            observed_xml("app.xml", xml_fixture("fixture.AppTest", failed=True)),
            observed_xml("missing.xml", None),
        ])
        del tasks.observations[CORE_TASK]
        result = self.collect(plan, files, sdk, tasks)
        self.rejected(result, "TASK_TEST_FAILURE")
        for code in ("SDK_OUTPUT_MISSING", "TASK_XML_BYTES_MISSING", "TASK_OBSERVATION_MISSING"):
            self.assertIn(code, result["collectionIssues"])
            self.assertIn(code, result["validation"]["errors"])
        self.assertEqual({CANONICAL, ISOLATED}, set(result["validation"]["verifiedArtifacts"]))
        self.assertEqual(counts(2, 1, failures=1), result["validation"]["counts"]["fresh"])
        self.assertEqual(counts(2, 1, failures=1), result["validation"]["tasks"][APP_TASK]["counts"])
        self.assertEqual("NOT_RUN", result["validation"]["tasks"][CORE_TASK]["outcome"])

    def test_global_small_xml_entry_budget_retains_earlier_known_failure(self):
        plan, files, sdk, tasks = fixture()
        tasks.observations[APP_TASK] = task("EXECUTED", [
            observed_xml("app.xml", xml_fixture("fixture.AppTest", failed=True)),
        ])
        # Two individually valid-sized lists exceed a global entry cap, despite
        # carrying no XML payload bytes. No large allocation or test-only limit.
        for group in range(2):
            task_id = ":zz-small-%d:test" % group
            plan["tasks"][task_id] = {
                "variant": "canonical", "allowNoSource": False, "inputSha256": INPUT,
            }
            tasks.observations[task_id] = task("EXECUTED", [
                observed_xml("small-%d-%03d.xml" % (group, i), b"")
                for i in range(300)
            ])
        result = self.collect(plan, files, sdk, tasks)
        self.rejected(result, "XML_ENTRY_LIMIT")
        self.assertIn("XML_ENTRY_LIMIT", result["collectionIssues"])
        self.assertIn("TASK_TEST_FAILURE", result["validation"]["errors"])
        self.assertEqual(set(ARTIFACT_IDS), set(result["validation"]["verifiedArtifacts"]))
        self.assertEqual(counts(2, 1, failures=1), result["validation"]["tasks"][APP_TASK]["counts"])
        self.assertEqual(counts(4, 3, failures=1), result["validation"]["counts"]["fresh"])
        self.assertLessEqual(sum(len(item["xml"]) for item in result["receipt"]["tasks"]), 512)
        self.assertLessEqual(len(json.dumps(result["receipt"]).encode("utf-8")), MAX_JSON)
        self.assertNotIn("JSON_TOO_LARGE", result["validation"]["errors"])

    def test_long_small_metadata_cannot_overflow_validator_receipt_or_erase_verified_prefix(self):
        plan, files, sdk, tasks = fixture()
        tasks.observations[APP_TASK] = task("EXECUTED", [
            observed_xml("app.xml", xml_fixture("fixture.AppTest", failed=True)),
        ])
        # Fewer than 512 task/XML entries, each ID within 256 chars; together
        # their JSON metadata exceeds MAX_JSON while payload bytes remain tiny.
        for i in range(420):
            task_id = ":zz-size-%03d-" % i + "t" * 230
            file_id = "small-%03d-" % i + "f" * 230
            plan["tasks"][task_id] = {
                "variant": "canonical", "allowNoSource": False, "inputSha256": INPUT,
            }
            tasks.observations[task_id] = task("EXECUTED", [observed_xml(file_id, b"")])
        result = self.collect(plan, files, sdk, tasks)
        self.rejected(result, "RECEIPT_METADATA_LIMIT")
        self.assertIn("RECEIPT_METADATA_LIMIT", result["collectionIssues"])
        self.assertIn("TASK_TEST_FAILURE", result["validation"]["errors"])
        self.assertNotIn("JSON_TOO_LARGE", result["validation"]["errors"])
        self.assertEqual(set(ARTIFACT_IDS), set(result["validation"]["verifiedArtifacts"]))
        self.assertEqual(counts(2, 1, failures=1), result["validation"]["tasks"][APP_TASK]["counts"])
        self.assertEqual(counts(4, 3, failures=1), result["validation"]["counts"]["fresh"])
        self.assertLessEqual(len(json.dumps(result["receipt"]).encode("utf-8")), MAX_JSON)
        self.assertLess(len(result["receipt"]["tasks"]), len(plan["tasks"]))
        # Repetition of the same generated input must truncate/stop identically.
        self.assertEqual(result, self.collect(plan, FakeArtifactSource(), FakeSdkInspector(), tasks))

    def test_prior_metadata_aggregate_node_or_string_budget_rejects_whole_untrusted_ledger(self):
        # Both inputs obey existing per-container length, depth and per-string
        # limits. 17*512 scalar nodes and 6*192*256 string bytes respectively
        # cross independent aggregate budgets, not the current XML byte cap.
        fanouts = (
            [[0] * 512 for _ in range(17)],
            [["x" * 256] * 192 for _ in range(6)],
        )
        for fanout in fanouts:
            with self.subTest(lists=len(fanout)):
                plan, files, sdk, tasks = fixture()
                tasks.observations[CORE_TASK] = task("UP_TO_DATE")
                prior = prior_core()
                prior["tasks"][":unused-invented-prior:test"] = {"nested": fanout}
                # An invalid prior ledger must not poison fresh evidence via an
                # otherwise colliding prior XML id or confer a reused success.
                prior["xmlBytes"]["app.xml"] = b""
                result = self.collect(plan, files, sdk, tasks, prior)
                self.rejected(result, "PRIOR_METADATA_LIMIT")
                self.assertIn("PRIOR_METADATA_LIMIT", result["collectionIssues"])
                self.assertIn("TASK_REUSE_UNBOUND", result["validation"]["errors"])
                self.assertNotIn("XML_ID_COLLISION", result["collectionIssues"])
                self.assertEqual(counts(2, 2), result["validation"]["counts"]["fresh"])
                self.assertEqual(counts(), result["validation"]["counts"]["reused"])
                self.assertEqual(set(ARTIFACT_IDS), set(result["validation"]["verifiedArtifacts"]))
                self.assertLessEqual(len(json.dumps(result["receipt"]).encode("utf-8")), MAX_JSON)


if __name__ == "__main__":
    unittest.main()
