"""Generated-only test contract. No SDK, real APK, filesystem collection or network."""
import copy
import hashlib
import json
import unittest

from tools.validate_android_qa_receipt import validate_receipt


COMMIT = "a" * 40
SIGNER = "b" * 64
OTHER_SIGNER = "c" * 64
INPUT = "d" * 64
START = "2026-01-01T10:00:00Z"
END = "2026-01-01T10:01:00Z"
FRESH = "2026-01-01T10:00:30Z"
STALE = "2026-01-01T09:59:59Z"
APP_TASK = ":app:testPrimaryDebugUnitTest"
CORE_TASK = ":propagation-contract:test"
OPTIONAL_TASK = ":fixture-optional:test"
POLICY = {
    APP_TASK: {"variant": "canonical", "allowNoSource": False},
    CORE_TASK: {"variant": "canonical", "allowNoSource": False},
    OPTIONAL_TASK: {"variant": "canonical", "allowNoSource": True},
}
CANONICAL = "canonical-app"
ISOLATED = "isolated-app"
ISOLATED_TEST = "isolated-test"


def sha(data):
    return hashlib.sha256(data).hexdigest()


def xml_fixture(class_name, failure=False, skipped=False):
    """Two invented testcase elements; no real reports or runtime data."""
    first = '<testcase name="first" classname="%s"/>' % class_name
    outcome = '<failure message="invented assertion"/>' if failure else (
        "<skipped/>" if skipped else ""
    )
    second = '<testcase name="second" classname="%s">%s</testcase>' % (
        class_name, outcome
    )
    return (
        '<testsuite name="%s" tests="2" failures="%d" errors="0" skipped="%d">%s%s</testsuite>'
        % (class_name, int(failure), int(skipped), first, second)
    ).encode("ascii")


def counts(tests=0, passed=0, failures=0, errors=0, skipped=0):
    return {
        "tests": tests, "passed": passed, "failures": failures,
        "errors": errors, "skipped": skipped,
    }


def fixture():
    # These bytes are deliberately not APKs; metadata simulates a trusted SDK collector.
    files = {
        CANONICAL: b"invented canonical artifact bytes",
        ISOLATED: b"invented isolated application bytes",
        ISOLATED_TEST: b"invented isolated instrumentation bytes",
    }
    meta = [
        (CANONICAL, "canonical", "app", "horizon.observatory.v2.debug"),
        (ISOLATED, "isolated", "app", "horizon.observatory.v2.debug.navlab"),
        (ISOLATED_TEST, "isolated", "test", "horizon.observatory.v2.debug.navlab.test"),
    ]
    artifacts = []
    for artifact_id, variant, kind, package in meta:
        is_test = kind == "test"
        artifacts.append({
            "artifactId": artifact_id,
            "variant": variant,
            "kind": kind,
            "package": package,
            "size": len(files[artifact_id]),
            "sha256": sha(files[artifact_id]),
            "signatureExit": 0,
            "signerSha256": [SIGNER],
            "runner": "androidx.test.runner.AndroidJUnitRunner" if is_test else None,
            "targetPackage": "horizon.observatory.v2.debug.navlab" if is_test else None,
            "processOverrides": [],
            "targetProcesses": [],
        })
    xml = {
        "app.xml": xml_fixture("fixture.AppTest", skipped=True),
        "core.xml": xml_fixture("fixture.CoreTest"),
    }
    tasks = [
        executed(APP_TASK, "app.xml", xml["app.xml"]),
        executed(CORE_TASK, "core.xml", xml["core.xml"]),
        {
            "taskId": OPTIONAL_TASK, "variant": "canonical",
            "outcome": "NO_SOURCE", "inputSha256": INPUT, "xml": [],
        },
    ]
    receipt = {
        "schemaVersion": 1, "checkoutSha": COMMIT,
        "startUtc": START, "endUtc": END, "artifacts": artifacts, "tasks": tasks,
    }
    return receipt, files, xml


def executed(task, file_id, data, timestamp=FRESH):
    return {
        "taskId": task, "variant": "canonical", "outcome": "EXECUTED",
        "inputSha256": INPUT,
        "xml": [{"fileId": file_id, "sha256": sha(data), "lastWriteUtc": timestamp}],
    }


def up_to_date(task):
    return {
        "taskId": task, "variant": "canonical", "outcome": "UP_TO_DATE",
        "inputSha256": INPUT, "xml": [],
    }


def prior_core(xml):
    # Independent prior-success ledger, not caller-supplied receipt metadata.
    return {
        CORE_TASK: {
            "taskId": CORE_TASK, "variant": "canonical", "checkoutSha": COMMIT,
            "inputSha256": INPUT, "gateStatus": "PASS",
            "xml": [{"fileId": "core.xml", "sha256": sha(xml["core.xml"])}],
            "counts": counts(2, 2),
        }
    }


class AndroidQaReceiptTest(unittest.TestCase):
    def validate(self, receipt, files, xml, prior=None):
        data = receipt if isinstance(receipt, str) else json.dumps(receipt)
        return validate_receipt(data, files, xml, POLICY, prior or {})

    def assert_rejected(self, report, code, status="FAIL"):
        self.assertEqual(status, report["gateStatus"])
        self.assertIn(code, report["errors"])
        self.assertFalse(report["deviceQualified"])

    def test_valid_canonical_and_isolated_pair_pass(self):
        receipt, files, xml = fixture()
        report = self.validate(receipt, files, xml)
        self.assertEqual("PASS", report["gateStatus"])
        self.assertEqual([], report["errors"])
        self.assertEqual(COMMIT, report["checkoutSha"])
        self.assertEqual(1, report["schemaVersion"])
        self.assertFalse(report["deviceQualified"])
        self.assertEqual({CANONICAL, ISOLATED, ISOLATED_TEST}, set(report["verifiedArtifacts"]))
        self.assertEqual(counts(4, 3, skipped=1), report["counts"]["fresh"])
        self.assertEqual(counts(), report["counts"]["reused"])
        self.assertEqual("NO_SOURCE", report["tasks"][OPTIONAL_TASK]["outcome"])
        self.assertEqual(report, self.validate(receipt, files, xml))

    def test_wrong_variant_package_or_duplicate_artifact_fails(self):
        for field, value, code in (
            ("variant", "isolated", "ARTIFACT_VARIANT"),
            ("package", "horizon.observatory.v2.debug.navlab", "ARTIFACT_PACKAGE"),
        ):
            with self.subTest(field=field):
                receipt, files, xml = fixture()
                receipt["artifacts"][0][field] = value
                result = self.validate(receipt, files, xml)
                self.assert_rejected(result, code)
                self.assertNotIn(CANONICAL, result["verifiedArtifacts"])
                self.assertIn(ISOLATED, result["verifiedArtifacts"])
        receipt, files, xml = fixture()
        receipt["artifacts"].append(copy.deepcopy(receipt["artifacts"][0]))
        self.assert_rejected(self.validate(receipt, files, xml), "ARTIFACT_DUPLICATE")

    def test_signature_exit_or_mismatched_test_signer_fails(self):
        for value, field, code in (
            (1, "signatureExit", "SIGNATURE_VERIFY"),
            ([OTHER_SIGNER], "signerSha256", "SIGNER_MISMATCH"),
            ([SIGNER, OTHER_SIGNER], "signerSha256", "SIGNATURE_SIGNER_COUNT"),
        ):
            with self.subTest(field=field, value=value):
                receipt, files, xml = fixture()
                receipt["artifacts"][2][field] = value
                result = self.validate(receipt, files, xml)
                self.assert_rejected(result, code)
                self.assertNotIn(ISOLATED_TEST, result["verifiedArtifacts"])

    def test_wrong_runner_target_or_process_override_fails(self):
        for field, value in (
            ("runner", "fixture.WrongRunner"),
            ("targetPackage", "horizon.observatory.v2.debug"),
            ("processOverrides", ["fixture.foreign"]),
            ("targetProcesses", ["*"]),
        ):
            with self.subTest(field=field):
                receipt, files, xml = fixture()
                receipt["artifacts"][2][field] = value
                result = self.validate(receipt, files, xml)
                self.assert_rejected(result, "MANIFEST_IDENTITY")
                self.assertNotIn(ISOLATED_TEST, result["verifiedArtifacts"])

    def test_hash_or_length_mismatch_fails(self):
        receipt, files, xml = fixture()
        files[ISOLATED] = b"x" * len(files[ISOLATED])
        self.assert_rejected(self.validate(receipt, files, xml), "HASH_MISMATCH")
        receipt, files, xml = fixture()
        receipt["artifacts"][1]["size"] += 1
        self.assert_rejected(self.validate(receipt, files, xml), "SIZE_MISMATCH")
        receipt, files, xml = fixture()
        del files[ISOLATED_TEST]
        self.assert_rejected(
            self.validate(receipt, files, xml), "ARTIFACT_BYTES_MISSING", "INCOMPLETE"
        )

    def test_executed_task_requires_fresh_unique_xml_and_zero_failures(self):
        receipt, files, xml = fixture()
        receipt["tasks"][0]["xml"][0]["lastWriteUtc"] = STALE
        self.assert_rejected(self.validate(receipt, files, xml), "XML_STALE")
        receipt, files, xml = fixture()
        xml["duplicate.xml"] = xml["app.xml"]
        receipt["tasks"][0]["xml"].append(
            {"fileId": "duplicate.xml", "sha256": sha(xml["duplicate.xml"]), "lastWriteUtc": FRESH}
        )
        self.assert_rejected(self.validate(receipt, files, xml), "XML_DUPLICATE_CLASS")
        receipt, files, xml = fixture()
        xml["app.xml"] = xml_fixture("fixture.AppTest", failure=True)
        receipt["tasks"][0] = executed(APP_TASK, "app.xml", xml["app.xml"])
        result = self.validate(receipt, files, xml)
        self.assert_rejected(result, "TASK_TEST_FAILURE")
        self.assertEqual(1, result["counts"]["fresh"]["failures"])
        self.assertEqual("EXECUTED", result["tasks"][APP_TASK]["outcome"])

    def test_up_to_date_requires_bound_prior_success_and_unchanged_input_identity(self):
        receipt, files, xml = fixture()
        receipt["tasks"][1] = up_to_date(CORE_TASK)
        prior = prior_core(xml)
        result = self.validate(receipt, files, xml, prior)
        self.assertEqual("PASS", result["gateStatus"])
        self.assertEqual(counts(2, 1, skipped=1), result["counts"]["fresh"])
        self.assertEqual(counts(2, 2), result["counts"]["reused"])
        self.assertEqual("UP_TO_DATE", result["tasks"][CORE_TASK]["outcome"])
        self.assert_rejected(self.validate(receipt, files, xml), "TASK_REUSE_UNBOUND", "INCOMPLETE")
        for field, value in (
            ("checkoutSha", "e" * 40), ("inputSha256", "f" * 64),
            ("variant", "isolated"), ("gateStatus", "FAIL"),
            ("xml", []), ("xml", [{"fileId": "core.xml", "sha256": "0" * 64}]),
            ("counts", counts(2, 1, failures=1)),
        ):
            with self.subTest(field=field):
                changed = copy.deepcopy(prior)
                changed[CORE_TASK][field] = value
                self.assert_rejected(
                    self.validate(receipt, files, xml, changed), "TASK_REUSE_UNBOUND", "INCOMPLETE"
                )

    def test_no_source_only_when_allowlisted_and_not_counted_as_pass(self):
        receipt, files, xml = fixture()
        result = self.validate(receipt, files, xml)
        self.assertEqual(counts(), result["tasks"][OPTIONAL_TASK]["counts"])
        self.assertEqual("NO_SOURCE", result["tasks"][OPTIONAL_TASK]["outcome"])
        receipt["tasks"][0]["outcome"] = "NO_SOURCE"
        receipt["tasks"][0]["xml"] = []
        self.assert_rejected(self.validate(receipt, files, xml), "TASK_NO_SOURCE_NOT_ALLOWED")
        receipt, files, xml = fixture()
        receipt["tasks"][2]["xml"] = receipt["tasks"][0]["xml"]
        self.assert_rejected(self.validate(receipt, files, xml), "TASK_NO_SOURCE_HAS_XML")

    def test_not_run_or_missing_required_task_is_incomplete_and_preserves_partial(self):
        for remove in (False, True):
            with self.subTest(remove=remove):
                receipt, files, xml = fixture()
                if remove:
                    receipt["tasks"].pop(1)
                    code = "TASK_REQUIRED_MISSING"
                else:
                    receipt["tasks"][1]["outcome"] = "NOT_RUN"
                    receipt["tasks"][1]["xml"] = []
                    code = "TASK_REQUIRED_NOT_RUN"
                result = self.validate(receipt, files, xml)
                self.assert_rejected(result, code, "INCOMPLETE")
                self.assertEqual({CANONICAL, ISOLATED, ISOLATED_TEST}, set(result["verifiedArtifacts"]))
                self.assertEqual(counts(2, 1, skipped=1), result["counts"]["fresh"])
                self.assertEqual("NOT_RUN", result["tasks"][CORE_TASK]["outcome"])

    def test_duplicate_malformed_version_or_out_of_window_xml_fails(self):
        receipt, files, xml = fixture()
        raw = json.dumps(receipt)
        self.assert_rejected(
            self.validate(raw.replace('"schemaVersion": 1', '"schemaVersion": 1, "schemaVersion": 1'), files, xml),
            "JSON_DUPLICATE_KEY",
        )
        self.assert_rejected(self.validate("{", files, xml), "JSON_INVALID")
        changed = copy.deepcopy(receipt)
        changed["schemaVersion"] = 2
        self.assert_rejected(self.validate(changed, files, xml), "SCHEMA_UNSUPPORTED")
        changed = copy.deepcopy(receipt)
        changed["unexpected"] = True
        self.assert_rejected(self.validate(changed, files, xml), "SCHEMA_UNKNOWN_FIELD")
        changed = copy.deepcopy(receipt)
        changed["tasks"][0]["xml"][0]["lastWriteUtc"] = "2026-01-01T10:01:01Z"
        self.assert_rejected(self.validate(changed, files, xml), "XML_STALE")
        changed = copy.deepcopy(receipt)
        xml["app.xml"] = b"<testsuite>"
        changed["tasks"][0] = executed(APP_TASK, "app.xml", xml["app.xml"])
        self.assert_rejected(self.validate(changed, files, xml), "XML_MALFORMED")


    def test_receipt_xml_and_metadata_bounds_and_prohibited_declarations(self):
        receipt, files, xml = fixture()
        raw = json.dumps(receipt)
        self.assert_rejected(
            self.validate(raw + " " * (256 * 1024 + 1 - len(raw.encode("utf-8"))), files, xml),
            "JSON_TOO_LARGE",
        )
        receipt, files, xml = fixture()
        receipt["artifacts"][0]["package"] = "x" * 257
        self.assert_rejected(self.validate(receipt, files, xml), "METADATA_TOO_LARGE")
        receipt, files, xml = fixture()
        receipt["tasks"] = [copy.deepcopy(receipt["tasks"][0]) for _ in range(513)]
        self.assertLess(len(json.dumps(receipt).encode("utf-8")), 256 * 1024)
        self.assert_rejected(self.validate(receipt, files, xml), "METADATA_TOO_LARGE")
        receipt, files, xml = fixture()
        xml["app.xml"] += b" " * (1024 * 1024 + 1 - len(xml["app.xml"]))
        receipt["tasks"][0] = executed(APP_TASK, "app.xml", xml["app.xml"])
        self.assert_rejected(self.validate(receipt, files, xml), "XML_TOO_LARGE")
        for declaration in (
            b'<!DOCTYPE testsuite><testsuite name="fixture" tests="0" failures="0" errors="0" skipped="0"/>',
            b'<!DOCTYPE testsuite [<!ENTITY fixture "invented">]><testsuite name="&fixture;" tests="0" failures="0" errors="0" skipped="0"/>',
            b'<!ENTITY fixture "invented"><testsuite name="fixture" tests="0" failures="0" errors="0" skipped="0"/>',
        ):
            with self.subTest(declaration=declaration):
                receipt, files, xml = fixture()
                xml["app.xml"] = declaration
                receipt["tasks"][0] = executed(APP_TASK, "app.xml", declaration)
                self.assert_rejected(self.validate(receipt, files, xml), "XML_PROHIBITED_DECLARATION")

    def test_nested_duplicate_keys_and_duplicate_task_or_xml_identity(self):
        receipt, files, xml = fixture()
        raw = json.dumps(receipt).replace('"signatureExit": 0', '"signatureExit": 0, "signatureExit": 0', 1)
        self.assert_rejected(self.validate(raw, files, xml), "JSON_DUPLICATE_KEY")
        receipt, files, xml = fixture()
        receipt["tasks"].append(copy.deepcopy(receipt["tasks"][0]))
        self.assert_rejected(self.validate(receipt, files, xml), "TASK_DUPLICATE")
        receipt, files, xml = fixture()
        receipt["tasks"][0]["xml"].append(copy.deepcopy(receipt["tasks"][0]["xml"][0]))
        self.assert_rejected(self.validate(receipt, files, xml), "XML_DUPLICATE_ID")
        receipt, files, xml = fixture()
        receipt["tasks"][1]["xml"] = copy.deepcopy(receipt["tasks"][0]["xml"])
        self.assert_rejected(self.validate(receipt, files, xml), "XML_DUPLICATE_ID")

    def test_independent_task_variant_empty_execution_and_inconsistent_testcase_counts(self):
        receipt, files, xml = fixture()
        receipt["tasks"][0]["variant"] = "isolated"
        self.assert_rejected(self.validate(receipt, files, xml), "TASK_VARIANT")
        receipt, files, xml = fixture()
        receipt["tasks"][0]["xml"] = []
        self.assert_rejected(self.validate(receipt, files, xml), "XML_REQUIRED_MISSING", "INCOMPLETE")
        for old, new in (
            (b'tests="2"', b'tests="3"'),
            (b'failures="0"', b'failures="1"'),
            (b'errors="0"', b'errors="1"'),
            (b'skipped="1"', b'skipped="0"'),
            (b'tests="2"', b'tests="-2"'),
        ):
            with self.subTest(old=old, new=new):
                receipt, files, xml = fixture()
                self.assertIn(old, xml["app.xml"])
                xml["app.xml"] = xml["app.xml"].replace(old, new, 1)
                receipt["tasks"][0] = executed(APP_TASK, "app.xml", xml["app.xml"])
                self.assert_rejected(self.validate(receipt, files, xml), "XML_COUNT_MISMATCH")

    def test_mixed_fail_and_incomplete_preserves_partial_and_fails_closed(self):
        receipt, files, xml = fixture()
        receipt["artifacts"][0]["package"] = "fixture.wrong.package"
        receipt["tasks"].pop(1)
        result = self.validate(receipt, files, xml)
        self.assert_rejected(result, "ARTIFACT_PACKAGE")
        self.assertIn("TASK_REQUIRED_MISSING", result["errors"])
        self.assertEqual({ISOLATED, ISOLATED_TEST}, set(result["verifiedArtifacts"]))
        self.assertEqual(counts(2, 1, skipped=1), result["counts"]["fresh"])
        self.assertEqual("NOT_RUN", result["tasks"][CORE_TASK]["outcome"])
        self.assertEqual(result, self.validate(receipt, files, xml))


    def test_same_task_missing_xml_never_erases_known_failure_in_either_order(self):
        results = []
        for reverse in (False, True):
            with self.subTest(reverse=reverse):
                receipt, files, xml = fixture()
                xml["app.xml"] = xml_fixture("fixture.AppTest", failure=True)
                receipt["tasks"][0] = executed(APP_TASK, "app.xml", xml["app.xml"])
                missing = {"fileId": "missing.xml", "sha256": sha(b"invented absent XML"), "lastWriteUtc": FRESH}
                receipt["tasks"][0]["xml"].append(missing)
                if reverse:
                    receipt["tasks"][0]["xml"].reverse()
                result = self.validate(receipt, files, xml)
                self.assert_rejected(result, "TASK_TEST_FAILURE")
                self.assertIn("XML_BYTES_MISSING", result["errors"])
                self.assertEqual(counts(2, 1, failures=1), result["tasks"][APP_TASK]["counts"])
                self.assertEqual(counts(4, 3, failures=1), result["counts"]["fresh"])
                self.assertEqual("EXECUTED", result["tasks"][APP_TASK]["outcome"])
                results.append(result)
        self.assertEqual(results[0], results[1])

    def test_duplicate_xml_identity_or_class_excludes_ambiguous_evidence_only(self):
        for same_id in (True, False):
            with self.subTest(same_id=same_id):
                receipt, files, xml = fixture()
                xml["app.xml"] = xml_fixture("fixture.AppTest", failure=True)
                receipt["tasks"][0] = executed(APP_TASK, "app.xml", xml["app.xml"])
                xml["ambiguous.xml"] = xml_fixture("fixture.AmbiguousTest")
                xml["duplicate.xml"] = xml["ambiguous.xml"]
                first = {"fileId": "ambiguous.xml", "sha256": sha(xml["ambiguous.xml"]), "lastWriteUtc": FRESH}
                second = copy.deepcopy(first)
                if not same_id:
                    second["fileId"] = "duplicate.xml"
                receipt["tasks"][0]["xml"].extend([first, second])
                result = self.validate(receipt, files, xml)
                self.assert_rejected(result, "XML_DUPLICATE_ID" if same_id else "XML_DUPLICATE_CLASS")
                self.assertIn("TASK_TEST_FAILURE", result["errors"])
                self.assertEqual(counts(2, 1, failures=1), result["tasks"][APP_TASK]["counts"])
                self.assertEqual(counts(4, 3, failures=1), result["counts"]["fresh"])

    def test_nested_testcase_cannot_be_hidden_in_ignored_xml_children(self):
        hidden = b'<testcase name="hidden" classname="fixture.AppTest"/>'
        for old, replacement in (
            (b"</testsuite>", b"<properties>" + hidden + b"</properties></testsuite>"),
            (b"<skipped/>", b"<skipped>" + hidden + b"</skipped>"),
        ):
            with self.subTest(old=old):
                receipt, files, xml = fixture()
                xml["app.xml"] = xml["app.xml"].replace(old, replacement, 1)
                receipt["tasks"][0] = executed(APP_TASK, "app.xml", xml["app.xml"])
                result = self.validate(receipt, files, xml)
                self.assert_rejected(result, "XML_MALFORMED")
                self.assertEqual(counts(), result["tasks"][APP_TASK]["counts"])
                self.assertEqual(counts(2, 2), result["counts"]["fresh"])


if __name__ == "__main__":
    unittest.main()
