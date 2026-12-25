"""Pure, bounded Android QA receipt validation. No collection, CLI, or publication."""
from collections import Counter
from collections.abc import Mapping
from datetime import datetime
import hashlib
import json
import re
import xml.etree.ElementTree as ET

MAX_JSON = 256 * 1024
MAX_XML = 1024 * 1024
MAX_STRING = 256
MAX_ENTRIES = 512
MAX_DEPTH = 16
MAX_INTEGER = 2 ** 31 - 1
MAX_XML_CASES = 10000
MAX_ARTIFACT_BYTES = MAX_INTEGER
HEX40 = re.compile(r"[0-9a-f]{40}")
HEX64 = re.compile(r"[0-9a-fA-F]{64}")
UTC = re.compile(r"(\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2})(?:\.(\d{1,9}))?Z")
DECIMAL = re.compile(r"0|[1-9][0-9]{0,9}")
DECLARATION = re.compile(r"<!\s*(?:DOCTYPE|ENTITY)\b", re.IGNORECASE)
ENCODING = re.compile(r"\bencoding\s*=\s*(['\"])([^'\"]+)\1", re.IGNORECASE)
COUNT_KEYS = ("tests", "passed", "failures", "errors", "skipped")
ARTIFACTS = {
    "canonical-app": ("canonical", "app", "horizon.observatory.v2.debug"),
    "isolated-app": ("isolated", "app", "horizon.observatory.v2.debug.navlab"),
    "isolated-test": ("isolated", "test", "horizon.observatory.v2.debug.navlab.test"),
}
ROOT_KEYS = {"schemaVersion", "checkoutSha", "startUtc", "endUtc", "artifacts", "tasks"}
ARTIFACT_KEYS = {
    "artifactId", "variant", "kind", "package", "size", "sha256", "signatureExit",
    "signerSha256", "runner", "targetPackage", "processOverrides", "targetProcesses",
}
TASK_KEYS = {"taskId", "variant", "outcome", "inputSha256", "xml"}
PRIOR_KEYS = {"taskId", "variant", "checkoutSha", "inputSha256", "gateStatus", "xml", "counts"}


class _Invalid(Exception):
    def __init__(self, code, incomplete=False):
        self.code = code
        self.incomplete = incomplete


def _require(condition, code, incomplete=False):
    if not condition:
        raise _Invalid(code, incomplete)


def _counts():
    return dict.fromkeys(COUNT_KEYS, 0)


def _add_counts(target, source):
    updated = {key: target[key] + source[key] for key in COUNT_KEYS}
    _require(all(n <= MAX_INTEGER for n in updated.values()), "XML_COUNT_MISMATCH")
    target.update(updated)


def _exact(value, keys):
    _require(type(value) is dict, "SCHEMA_INVALID_TYPE")
    _require(not (value.keys() - keys), "SCHEMA_UNKNOWN_FIELD")
    _require(not (keys - value.keys()), "SCHEMA_MISSING_FIELD")


def _identifier(value):
    return type(value) is str and 0 < len(value) <= MAX_STRING and all(
        32 <= ord(ch) < 127 for ch in value
    )


def _hex(value, pattern):
    return type(value) is str and pattern.fullmatch(value) is not None


def _integer(value):
    return type(value) is int and 0 <= value <= MAX_INTEGER


def _time(value):
    _require(type(value) is str, "TIME_INVALID")
    match = UTC.fullmatch(value)
    _require(match is not None, "TIME_INVALID")
    try:
        # Keep nanosecond ordering exact instead of truncating to datetime microseconds.
        second = datetime.strptime(match.group(1), "%Y-%m-%dT%H:%M:%S")
    except ValueError:
        raise _Invalid("TIME_INVALID") from None
    return second, int((match.group(2) or "").ljust(9, "0"))


def _pairs(pairs):
    _require(len(pairs) <= MAX_ENTRIES, "METADATA_TOO_LARGE")
    result = {}
    for key, value in pairs:
        _require(key not in result, "JSON_DUPLICATE_KEY")
        result[key] = value
    return result


def _json_int(text):
    _require(len(text) <= 11, "METADATA_TOO_LARGE")
    value = int(text)
    _require(abs(value) <= MAX_INTEGER, "METADATA_TOO_LARGE")
    return value


def _bad_number(_):
    raise _Invalid("JSON_INVALID")


def _bound_metadata(value):
    # Also used for the trusted, independently supplied policy and prior ledger.
    todo = [(value, 0)]
    while todo:
        current, depth = todo.pop()
        _require(depth <= MAX_DEPTH, "METADATA_TOO_LARGE")
        if type(current) is str:
            _require(len(current) <= MAX_STRING, "METADATA_TOO_LARGE")
        elif type(current) is dict:
            _require(len(current) <= MAX_ENTRIES, "METADATA_TOO_LARGE")
            for key, item in current.items():
                _require(type(key) is str and len(key) <= MAX_STRING, "METADATA_TOO_LARGE")
                todo.append((item, depth + 1))
        elif type(current) is list:
            _require(len(current) <= MAX_ENTRIES, "METADATA_TOO_LARGE")
            todo.extend((item, depth + 1) for item in current)
        elif type(current) is int:
            _require(abs(current) <= MAX_INTEGER, "METADATA_TOO_LARGE")
        else:
            _require(current is None or type(current) is bool, "SCHEMA_INVALID_TYPE")


def _parse_receipt(raw):
    _require(type(raw) is str, "JSON_INVALID")
    _require(len(raw) <= MAX_JSON, "JSON_TOO_LARGE")
    try:
        _require(len(raw.encode("utf-8")) <= MAX_JSON, "JSON_TOO_LARGE")
        value = json.loads(raw, object_pairs_hook=_pairs, parse_int=_json_int,
                           parse_float=_bad_number, parse_constant=_bad_number)
    except (ValueError, RecursionError, UnicodeError):
        raise _Invalid("JSON_INVALID") from None
    _bound_metadata(value)
    _exact(value, ROOT_KEYS)
    _require(type(value["schemaVersion"]) is int and value["schemaVersion"] == 1, "SCHEMA_UNSUPPORTED")
    _require(_hex(value["checkoutSha"], HEX40), "CHECKOUT_SHA_INVALID")
    _require(type(value["artifacts"]) is list and type(value["tasks"]) is list, "SCHEMA_INVALID_TYPE")
    start, end = _time(value["startUtc"]), _time(value["endUtc"])
    _require(start <= end, "TIME_INVALID")
    return value, start, end


def _byte_value(values, key, limit, missing_code, size_code):
    _require(key in values, missing_code, True)
    data = values[key]
    _require(type(data) is bytes, "SCHEMA_INVALID_TYPE")
    _require(len(data) <= limit, size_code)
    return data


def _digest(data, value):
    _require(_hex(value, HEX64), "HASH_INVALID")
    _require(hashlib.sha256(data).hexdigest() == value.lower(), "HASH_MISMATCH")


def _verify_artifact(item, artifact_id, files):
    _exact(item, ARTIFACT_KEYS)
    variant, kind, package = ARTIFACTS[artifact_id]
    _require(item["variant"] == variant and item["kind"] == kind, "ARTIFACT_VARIANT")
    _require(item["package"] == package, "ARTIFACT_PACKAGE")
    _require(type(item["signatureExit"]) is int and item["signatureExit"] == 0, "SIGNATURE_VERIFY")
    signers = item["signerSha256"]
    _require(type(signers) is list and len(signers) == 1, "SIGNATURE_SIGNER_COUNT")
    _require(_hex(signers[0], HEX64), "SIGNATURE_SIGNER_INVALID")
    runner = "androidx.test.runner.AndroidJUnitRunner" if kind == "test" else None
    target = ARTIFACTS["isolated-app"][2] if kind == "test" else None
    _require(item["runner"] == runner and item["targetPackage"] == target
             and item["processOverrides"] == [] and item["targetProcesses"] == [],
             "MANIFEST_IDENTITY")
    data = _byte_value(files, artifact_id, MAX_ARTIFACT_BYTES,
                       "ARTIFACT_BYTES_MISSING", "ARTIFACT_TOO_LARGE")
    _require(_integer(item["size"]) and len(data) > 0 and item["size"] == len(data), "SIZE_MISMATCH")
    _digest(data, item["sha256"])
    return signers[0].lower()


def _xml_number(value):
    _require(type(value) is str and DECIMAL.fullmatch(value) is not None, "XML_COUNT_MISMATCH")
    number = int(value)
    _require(number <= MAX_XML_CASES, "XML_COUNT_MISMATCH")
    return number


def _parse_xml(data):
    # Accept only strict UTF-8 (optional UTF-8 BOM). In particular, never scan
    # raw bytes for declarations and then hand a different encoding to a parser.
    try:
        text = data.decode("utf-8-sig", errors="strict")
    except UnicodeError:
        raise _Invalid("XML_MALFORMED") from None
    _require("\x00" not in text, "XML_MALFORMED")
    _require(DECLARATION.search(text) is None, "XML_PROHIBITED_DECLARATION")
    if text.startswith("<?xml"):
        end = text.find("?>")
        _require(0 <= end <= MAX_STRING, "XML_MALFORMED")
        encoding = ENCODING.search(text[:end])
        if encoding:
            charset = encoding.group(2).lower()
            _require(charset in ("utf-8", "us-ascii", "ascii"), "XML_MALFORMED")
            if charset != "utf-8":
                _require(text.isascii(), "XML_MALFORMED")
    try:
        root = ET.fromstring(text)
    except (ET.ParseError, ValueError, RecursionError):
        raise _Invalid("XML_MALFORMED") from None
    _require(root.tag == "testsuite" and _identifier(root.get("name")), "XML_MALFORMED")
    traversal = [(root, 0)]
    elements = 0
    while traversal:
        element, depth = traversal.pop()
        elements += 1
        _require(depth <= MAX_DEPTH and elements <= MAX_XML_CASES * 4,
                 "XML_MALFORMED")
        # Never allow a testcase to hide in a metadata or outcome subtree.
        _require(element.tag != "testcase" or depth == 1, "XML_MALFORMED")
        _require(len(element.attrib) <= MAX_ENTRIES and all(
            len(key) <= MAX_STRING and len(value) <= MAX_STRING
            for key, value in element.attrib.items()), "XML_MALFORMED")
        traversal.extend((child, depth + 1) for child in element)
    expected = {key: _xml_number(root.get(key)) for key in ("tests", "failures", "errors", "skipped")}
    actual = _counts()
    seen_cases = set()
    for child in root:
        if child.tag in ("properties", "system-out", "system-err"):
            continue
        _require(child.tag == "testcase", "XML_MALFORMED")
        name, classname = child.get("name"), child.get("classname")
        _require(_identifier(name) and classname == root.get("name"), "XML_MALFORMED")
        _require(name not in seen_cases, "XML_DUPLICATE_CASE")
        seen_cases.add(name)
        outcomes = [sub.tag for sub in child if sub.tag in ("failure", "error", "skipped")]
        _require(all(sub.tag in ("failure", "error", "skipped", "system-out", "system-err")
                     for sub in child), "XML_MALFORMED")
        _require(len(outcomes) <= 1, "XML_COUNT_MISMATCH")
        actual["tests"] += 1
        actual[{"failure": "failures", "error": "errors", "skipped": "skipped"}[
            outcomes[0]] if outcomes else "passed"] += 1
    _require(all(actual[key] == expected[key] for key in expected), "XML_COUNT_MISMATCH")
    return root.get("name"), actual


def _xml_item(item, xml_bytes, start=None, end=None):
    fresh = start is not None
    keys = {"fileId", "sha256", "lastWriteUtc"} if fresh else {"fileId", "sha256"}
    _exact(item, keys)
    file_id = item["fileId"]
    _require(_identifier(file_id), "XML_ID_INVALID")
    if fresh:
        _require(start <= _time(item["lastWriteUtc"]) <= end, "XML_STALE")
    data = _byte_value(xml_bytes, file_id, MAX_XML, "XML_BYTES_MISSING", "XML_TOO_LARGE")
    _digest(data, item["sha256"])
    return _parse_xml(data)


def _collect_xml_counts(items, xml_bytes, start=None, end=None, excluded_ids=()):
    """Retain independently verified counts; exclude every ambiguous ID/class."""
    result, issues = _counts(), []
    if type(items) is not list or not items:
        return result, [_Invalid("XML_REQUIRED_MISSING", True)]
    duplicate_ids = _duplicates(items, "fileId") | set(excluded_ids)
    by_class, duplicate_classes = {}, set()
    for item in items:
        try:
            _require(type(item) is dict and _identifier(item.get("fileId")), "XML_ID_INVALID")
            _require(item["fileId"] not in duplicate_ids, "XML_DUPLICATE_ID")
            classname, actual = _xml_item(item, xml_bytes, start, end)
            if classname in by_class:
                duplicate_classes.add(classname)
                issues.append(_Invalid("XML_DUPLICATE_CLASS"))
            else:
                by_class[classname] = actual
        except _Invalid as error:
            issues.append(error)
    for classname in sorted(by_class.keys() - duplicate_classes):
        _add_counts(result, by_class[classname])
    if not result["tests"] and not issues:
        issues.append(_Invalid("TASK_ZERO_TESTS", True))
    return result, issues


def _xml_counts(items, xml_bytes):
    # Historical reuse is deliberately all-or-nothing. A partially verified
    # prior receipt cannot be counted as a trusted successful predecessor.
    result, issues = _collect_xml_counts(items, xml_bytes)
    if issues:
        raise issues[0]
    return result


def _prior_counts(prior, task, checkout, xml_bytes):
    try:
        _bound_metadata(prior)
        _exact(prior, PRIOR_KEYS)
        _require(prior["taskId"] == task["taskId"] and prior["variant"] == task["variant"]
                 and prior["checkoutSha"] == checkout and prior["gateStatus"] == "PASS"
                 and _hex(prior["inputSha256"], HEX64)
                 and prior["inputSha256"].lower() == task["inputSha256"].lower(), "TASK_REUSE_UNBOUND")
        result = _xml_counts(prior["xml"], xml_bytes)
        _exact(prior["counts"], set(COUNT_KEYS))
        _require(all(_integer(prior["counts"][key]) for key in COUNT_KEYS)
                 and prior["counts"] == result
                 and not result["errors"] and not result["failures"], "TASK_REUSE_UNBOUND")
        return result
    except _Invalid:
        # A caller's historical claim without independently bound successful
        # evidence is not current execution, even if its JSON shape looks valid.
        raise _Invalid("TASK_REUSE_UNBOUND", True) from None


def _duplicates(items, key):
    return {value for value, n in Counter(
        item[key] for item in items
        if type(item) is dict and _identifier(item.get(key))
    ).items() if n > 1}


def validate_receipt(receipt_json, generated_artifact_bytes, generated_xml_bytes,
                     expected_task_policy, trusted_prior_success):
    """Return a deterministic partial receipt; FAIL takes priority over INCOMPLETE."""
    report = {
        "schemaVersion": 1, "checkoutSha": None, "gateStatus": "PASS",
        "errors": [], "verifiedArtifacts": [], "tasks": {},
        "counts": {"fresh": _counts(), "reused": _counts()}, "deviceQualified": False,
    }
    failures, incomplete = set(), set()

    def record(error):
        (incomplete if error.incomplete else failures).add(error.code)

    def finish():
        report["errors"] = sorted(failures | incomplete)
        report["gateStatus"] = "FAIL" if failures else "INCOMPLETE" if incomplete else "PASS"
        report["verifiedArtifacts"] = sorted(report["verifiedArtifacts"])
        report["tasks"] = dict(sorted(report["tasks"].items()))
        return report

    try:
        receipt, start, end = _parse_receipt(receipt_json)
        report["checkoutSha"] = receipt["checkoutSha"]
        _require(all(isinstance(value, Mapping) for value in (
            generated_artifact_bytes, generated_xml_bytes, trusted_prior_success
        )), "SCHEMA_INVALID_TYPE")
        _bound_metadata(expected_task_policy)
        _require(type(expected_task_policy) is dict and bool(expected_task_policy), "POLICY_INVALID")
        for task_id, policy in expected_task_policy.items():
            _require(_identifier(task_id) and type(policy) is dict and
                     policy.keys() == {"variant", "allowNoSource"} and
                     policy["variant"] in ("canonical", "isolated") and
                     type(policy["allowNoSource"]) is bool, "POLICY_INVALID")
    except _Invalid as error:
        record(error)
        return finish()

    duplicated = _duplicates(receipt["artifacts"], "artifactId")
    if duplicated:
        failures.add("ARTIFACT_DUPLICATE")
    signers, seen_artifacts = {}, set()
    for artifact in receipt["artifacts"]:
        try:
            _require(type(artifact) is dict and _identifier(artifact.get("artifactId")), "ARTIFACT_ID_INVALID")
            artifact_id = artifact["artifactId"]
            _require(artifact_id in ARTIFACTS, "ARTIFACT_ID_INVALID")
            seen_artifacts.add(artifact_id)
            if artifact_id in duplicated:
                continue
            signers[artifact_id] = _verify_artifact(artifact, artifact_id, generated_artifact_bytes)
        except _Invalid as error:
            record(error)
    if ARTIFACTS.keys() - seen_artifacts:
        incomplete.add("ARTIFACT_REQUIRED_MISSING")
    if "isolated-test" in signers:
        if "isolated-app" not in signers:
            incomplete.add("SIGNER_PAIR_UNBOUND")
            signers.pop("isolated-test")
        elif signers["isolated-test"] != signers["isolated-app"]:
            failures.add("SIGNER_MISMATCH")
            signers.pop("isolated-test")
    report["verifiedArtifacts"] = list(signers)

    duplicated_tasks = _duplicates(receipt["tasks"], "taskId")
    if duplicated_tasks:
        failures.add("TASK_DUPLICATE")
    all_xml_items = [entry for task in receipt["tasks"]
                     if type(task) is dict and type(task.get("xml")) is list
                     for entry in task["xml"]]
    # Reused XML is also evidence, not a way to count the same file twice.
    for task in receipt["tasks"]:
        if (type(task) is dict and _identifier(task.get("taskId")) and
                task.get("outcome") == "UP_TO_DATE"):
            prior = trusted_prior_success.get(task["taskId"])
            if type(prior) is dict and type(prior.get("xml")) is list:
                _entries = prior["xml"]
                if len(_entries) <= MAX_ENTRIES:
                    all_xml_items.extend(_entries)
    duplicated_xml = _duplicates(all_xml_items, "fileId")
    if duplicated_xml:
        failures.add("XML_DUPLICATE_ID")

    seen_tasks = set()
    for task in receipt["tasks"]:
        try:
            _exact(task, TASK_KEYS)
            task_id = task["taskId"]
            _require(_identifier(task_id) and task_id in expected_task_policy, "TASK_ID_INVALID")
            seen_tasks.add(task_id)
            if task_id in duplicated_tasks:
                continue
            outcome = task["outcome"]
            _require(type(outcome) is str and outcome in (
                "EXECUTED", "UP_TO_DATE", "NO_SOURCE", "NOT_RUN"), "TASK_OUTCOME_INVALID")
            detail = {"outcome": outcome, "counts": _counts()}
            report["tasks"][task_id] = detail
            policy = expected_task_policy[task_id]
            _require(task["variant"] == policy["variant"], "TASK_VARIANT")
            _require(_hex(task["inputSha256"], HEX64), "TASK_INPUT_ID_INVALID")
            items = task["xml"]
            _require(type(items) is list, "SCHEMA_INVALID_TYPE")
            if outcome == "EXECUTED":
                actual, issues = _collect_xml_counts(
                    items, generated_xml_bytes, start, end, duplicated_xml
                )
                for issue in issues:
                    record(issue)
                _add_counts(report["counts"]["fresh"], actual)
                detail["counts"] = actual
                if actual["failures"] or actual["errors"]:
                    failures.add("TASK_TEST_FAILURE")
            elif outcome == "UP_TO_DATE":
                _require(not items, "TASK_REUSE_HAS_XML")
                prior = trusted_prior_success.get(task_id)
                actual = _prior_counts(prior, task, receipt["checkoutSha"], generated_xml_bytes)
                if any(item["fileId"] in duplicated_xml for item in prior["xml"]):
                    continue
                _add_counts(report["counts"]["reused"], actual)
                detail["counts"] = actual
            elif outcome == "NO_SOURCE":
                _require(policy["allowNoSource"], "TASK_NO_SOURCE_NOT_ALLOWED")
                _require(not items, "TASK_NO_SOURCE_HAS_XML")
            else:
                _require(not items, "TASK_NOT_RUN_HAS_XML")
                incomplete.add("TASK_REQUIRED_NOT_RUN")
        except _Invalid as error:
            record(error)

    for task_id in expected_task_policy:
        if task_id not in seen_tasks:
            incomplete.add("TASK_REQUIRED_MISSING")
        if task_id not in report["tasks"]:
            report["tasks"][task_id] = {"outcome": "NOT_RUN", "counts": _counts()}
    return finish()
