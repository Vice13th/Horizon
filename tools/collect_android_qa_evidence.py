"""Pure generated-fixture adapter. No filesystem, SDK process, network or publication."""
from datetime import datetime
import hashlib
import json
import re

from tools.validate_android_qa_receipt import (
    ARTIFACTS, HEX40, HEX64, MAX_DEPTH, MAX_ENTRIES, MAX_INTEGER, MAX_JSON,
    MAX_STRING, MAX_XML, UTC, validate_receipt,
)

MAX_SDK_OUTPUT = 256 * 1024
MAX_SDK_LINES = 4096
MAX_SDK_LINE = 2048
MAX_SNAPSHOT = 64 * 1024 * 1024
MAX_XML_TOTAL = 32 * 1024 * 1024
MAX_XML_ENTRIES = 512
MAX_PRIOR_NODES = 8192
SAFE_ID = re.compile(r"[A-Za-z0-9_.:$-]{1,256}")
ANDROID_NS = "http://schemas.android.com/apk/res/android"
PACKAGE_LINE = re.compile(r"package:\s+name='([^']+)'(?:\s.*)?")
CERT_LINE = re.compile(r"Signer #1 certificate SHA-256 digest: ([0-9a-fA-F]{64})")
ELEMENT = re.compile(r"E: ([A-Za-z0-9_.:-]+)(?: \(line=\d+\))?")
ATTRIBUTE = re.compile(r"A: ([^\s=(]+)(?:\(0x[0-9a-fA-F]+\))?=(.+)")
QUOTED = re.compile(r'"([^"]*)"(?: \(Raw: "([^"]*)"\))?')
SDK_KEYS = {"snapshotSha256", "badgingExit", "badging", "signatureExit",
            "signature", "manifestExit", "manifest"}
PLAN_KEYS = {"checkoutSha", "startUtc", "endUtc", "tasks"}
PLAN_TASK_KEYS = {"variant", "allowNoSource", "inputSha256"}
OBSERVED_TASK_KEYS = {"variant", "outcome", "inputSha256", "xml"}
OBSERVED_XML_KEYS = {"fileId", "bytes", "lastWriteUtc"}


class _Issue(Exception):
    def __init__(self, code, incomplete=False):
        self.code = code
        self.incomplete = incomplete


def _check(condition, code, incomplete=False):
    if not condition:
        raise _Issue(code, incomplete)


def _identifier(value):
    return type(value) is str and SAFE_ID.fullmatch(value) is not None


def _hex(value, pattern):
    return type(value) is str and pattern.fullmatch(value) is not None


def _instant(value):
    _check(type(value) is str, "PLAN_INVALID")
    match = UTC.fullmatch(value)
    _check(match is not None, "PLAN_INVALID")
    try:
        second = datetime.strptime(match.group(1), "%Y-%m-%dT%H:%M:%S")
    except ValueError:
        raise _Issue("PLAN_INVALID") from None
    return second, int((match.group(2) or "").ljust(9, "0"))


def _plan(value):
    _check(type(value) is dict and value.keys() == PLAN_KEYS, "PLAN_INVALID")
    _check(_hex(value["checkoutSha"], HEX40), "PLAN_INVALID")
    _check(_instant(value["startUtc"]) <= _instant(value["endUtc"]), "PLAN_INVALID")
    tasks = value["tasks"]
    _check(type(tasks) is dict and 0 < len(tasks) <= MAX_ENTRIES, "PLAN_INVALID")
    for task_id, spec in tasks.items():
        _check(_identifier(task_id) and type(spec) is dict and spec.keys() == PLAN_TASK_KEYS
               and spec["variant"] in ("canonical", "isolated")
               and type(spec["allowNoSource"]) is bool and _hex(spec["inputSha256"], HEX64),
               "PLAN_INVALID")
    # Freeze independently supplied fields before invoking any callback.
    return {"checkoutSha": value["checkoutSha"], "startUtc": value["startUtc"],
            "endUtc": value["endUtc"],
            "tasks": {key: dict(spec) for key, spec in sorted(tasks.items())}}


def _snapshot(value, limit, missing_code, invalid_code):
    _check(value is not None, missing_code, True)
    _check(type(value) in (bytes, bytearray) and len(value) <= limit, invalid_code)
    return bytes(value)


def _sha(data):
    return hashlib.sha256(data).hexdigest()


def _lines(value):
    _check(type(value) is str, "SDK_OUTPUT_MISSING", True)
    _check(len(value) <= MAX_SDK_OUTPUT and "\x00" not in value, "SDK_OUTPUT_AMBIGUOUS")
    _check(bool(value.strip()), "SDK_OUTPUT_MISSING", True)
    try:
        _check(len(value.encode("utf-8")) <= MAX_SDK_OUTPUT, "SDK_OUTPUT_AMBIGUOUS")
    except UnicodeError:
        raise _Issue("SDK_OUTPUT_AMBIGUOUS") from None
    # The generated SDK grammar is ASCII. Other encodings/control separators
    # are not silently interpreted as authentic SDK line boundaries.
    _check(all(ch in "\r\n" or 32 <= ord(ch) < 127 for ch in value), "SDK_OUTPUT_AMBIGUOUS")
    lines = value.splitlines()
    _check(len(lines) <= MAX_SDK_LINES and all(len(line) <= MAX_SDK_LINE for line in lines),
           "SDK_OUTPUT_AMBIGUOUS")
    return lines


def _one(values):
    _check(bool(values), "SDK_OUTPUT_MISSING", True)
    _check(len(values) == 1, "SDK_OUTPUT_AMBIGUOUS")
    return values[0]


def _badging(value):
    lines = [line for line in _lines(value) if line.lstrip().startswith("package:")]
    line = _one(lines)
    match = PACKAGE_LINE.fullmatch(line)
    _check(match is not None and _identifier(match.group(1)), "SDK_OUTPUT_AMBIGUOUS")
    return match.group(1)


def _signer(value):
    output = _lines(value)
    lines = [line for line in output if "certificate SHA-256 digest:" in line]
    digest_line = _one(lines)
    signers = {signer_match.group(1) for line in output
               if (signer_match := re.match(r"^Signer #(\d+) ", line))}
    # Even extra signer metadata without a digest makes a one-signer claim ambiguous.
    _check(signers == {"1"}, "SDK_OUTPUT_AMBIGUOUS")
    match = CERT_LINE.fullmatch(digest_line)
    _check(match is not None, "SDK_OUTPUT_AMBIGUOUS")
    return match.group(1).lower()


def _quoted(raw):
    match = QUOTED.fullmatch(raw)
    _check(match is not None and _identifier(match.group(1))
           and (match.group(2) is None or match.group(1) == match.group(2)),
           "SDK_OUTPUT_AMBIGUOUS")
    return match.group(1)


def _manifest(text, kind):
    """Parse only the bounded known fake xmltree grammar, never guess an absent field."""
    stack, roots, packages, instrumentation = [], 0, [], []
    process, target_processes = set(), set()
    android_declared = False
    for line in _lines(text):
        if not line.strip():
            continue
        _check("\t" not in line, "SDK_OUTPUT_AMBIGUOUS")
        indent = len(line) - len(line.lstrip(" "))
        entry = line[indent:]
        if entry.startswith("N:"):
            _check(not stack, "SDK_OUTPUT_AMBIGUOUS")
            if entry.startswith("N: android="):
                _check(not android_declared and entry == "N: android=" + ANDROID_NS,
                       "SDK_OUTPUT_AMBIGUOUS")
                android_declared = True
            continue
        if entry.startswith("E:"):
            match = ELEMENT.fullmatch(entry)
            _check(match is not None, "SDK_OUTPUT_AMBIGUOUS")
            name = match.group(1)
            while stack and stack[-1][0] >= indent:
                stack.pop()
            if not stack:
                _check(name == "manifest", "SDK_OUTPUT_AMBIGUOUS")
                roots += 1
            else:
                _check(indent == stack[-1][0] + 2 and name != "manifest", "SDK_OUTPUT_AMBIGUOUS")
            record = {}
            if name == "instrumentation":
                _check(len(stack) == 1 and stack[0][1] == "manifest", "SDK_OUTPUT_AMBIGUOUS")
                instrumentation.append(record)
            stack.append((indent, name, record))
            continue
        _check(entry.startswith("A:") and stack and indent == stack[-1][0] + 2,
               "SDK_OUTPUT_AMBIGUOUS")
        match = ATTRIBUTE.fullmatch(entry)
        _check(match is not None, "SDK_OUTPUT_AMBIGUOUS")
        key, value = match.groups()
        _, name, record = stack[-1]
        if key == "package":
            _check(name == "manifest", "SDK_OUTPUT_AMBIGUOUS")
            packages.append(_quoted(value))
            continue
        if key.startswith(ANDROID_NS + ":"):
            attribute = key[len(ANDROID_NS) + 1:]
        elif key.startswith("android:") and android_declared:
            attribute = key[len("android:"):]
        else:
            # Unknown namespaces cannot masquerade as trusted Android attributes.
            _check(key.rsplit(":", 1)[-1] not in (
                "process", "isolatedProcess", "sharedUserId", "targetProcesses", "targetPackage"
            ), "SDK_OUTPUT_AMBIGUOUS")
            continue
        if attribute in ("process", "isolatedProcess", "sharedUserId"):
            process.add(attribute)  # Do not expose raw names or values.
        elif attribute == "targetProcesses":
            target_processes.add(attribute)
        elif name == "instrumentation" and attribute in ("name", "targetPackage"):
            _check(attribute not in record, "SDK_OUTPUT_AMBIGUOUS")
            record[attribute] = _quoted(value)
    _check(roots == 1, "SDK_OUTPUT_AMBIGUOUS" if roots else "SDK_OUTPUT_MISSING", not roots)
    package = _one(packages)
    if kind == "test":
        binding = _one(instrumentation)
        _check("name" in binding and "targetPackage" in binding, "SDK_OUTPUT_MISSING", True)
        runner, target = binding["name"], binding["targetPackage"]
    else:
        _check(not instrumentation, "SDK_OUTPUT_AMBIGUOUS")
        runner, target = None, None
    return package, runner, target, sorted(process), sorted(target_processes)


def _artifact(artifact_id, snapshot, observed):
    _check(observed is not None, "SDK_OUTPUT_MISSING", True)
    _check(type(observed) is dict and observed.keys() == SDK_KEYS, "SDK_OUTPUT_AMBIGUOUS")
    digest = _sha(snapshot)
    _check(_hex(observed["snapshotSha256"], HEX64)
           and observed["snapshotSha256"].lower() == digest, "SNAPSHOT_UNBOUND")
    _check(all(type(observed[key]) is int and observed[key] == 0
               for key in ("badgingExit", "signatureExit", "manifestExit")), "SDK_VERIFY_FAILED")
    variant, kind, _ = ARTIFACTS[artifact_id]
    package = _badging(observed["badging"])
    signer = _signer(observed["signature"])
    manifest_package, runner, target, process, target_processes = _manifest(observed["manifest"], kind)
    _check(package == manifest_package, "SDK_METADATA_CONFLICT")
    return {"artifactId": artifact_id, "variant": variant, "kind": kind, "package": package,
            "size": len(snapshot), "sha256": digest, "signatureExit": observed["signatureExit"],
            "signerSha256": [signer], "runner": runner, "targetPackage": target,
            "processOverrides": process, "targetProcesses": target_processes}


def _prior_string(value, budget):
    _check(type(value) is str and len(value) <= MAX_STRING, "PRIOR_EVIDENCE_INVALID")
    try:
        budget[1] += len(value.encode("utf-8"))
    except UnicodeError:
        raise _Issue("PRIOR_EVIDENCE_INVALID") from None
    _check(budget[1] <= MAX_JSON, "PRIOR_METADATA_LIMIT")


def _prior_node(budget):
    budget[0] += 1
    _check(budget[0] <= MAX_PRIOR_NODES, "PRIOR_METADATA_LIMIT")


def _freeze_prior(value, depth=0, budget=None):
    """Copy bounded plain metadata; one shared budget counts every key and node."""
    if budget is None:
        budget = [0, 0]
    _prior_node(budget)
    _check(depth <= MAX_DEPTH, "PRIOR_EVIDENCE_INVALID")
    if type(value) is dict:
        _check(len(value) <= MAX_ENTRIES, "PRIOR_EVIDENCE_INVALID")
        result = {}
        for key, item in value.items():
            _prior_node(budget)
            _prior_string(key, budget)
            result[key] = _freeze_prior(item, depth + 1, budget)
        return result
    if type(value) is list:
        _check(len(value) <= MAX_ENTRIES, "PRIOR_EVIDENCE_INVALID")
        return [_freeze_prior(item, depth + 1, budget) for item in value]
    if type(value) is str:
        _prior_string(value, budget)
    elif type(value) is int:
        _check(abs(value) <= MAX_INTEGER, "PRIOR_EVIDENCE_INVALID")
    else:
        _check(value is None or type(value) is bool, "PRIOR_EVIDENCE_INVALID")
    return value


def _json_size(value):
    return len(json.dumps(value).encode("utf-8"))


def _append_receipt_item(items, item, size):
    # Under the same default json.dumps encoding used in finish(), inserting a
    # list item adds its encoded length and, after the first item, exactly ', '.
    updated = size + _json_size(item) + (2 if items else 0)
    _check(updated <= MAX_JSON, "RECEIPT_METADATA_LIMIT")
    items.append(item)
    return updated


def collect_and_validate(trusted_plan, read_artifact, inspect_sdk, read_task, trusted_prior):
    """Collect injected generated observations, then delegate independent QA validation."""
    issues, hard = set(), set()

    def record(error):
        issues.add(error.code)
        if not error.incomplete:
            hard.add(error.code)

    receipt = {"schemaVersion": 1, "checkoutSha": None, "startUtc": None, "endUtc": None,
               "artifacts": [], "tasks": []}
    policy, artifacts, xml_bytes, prior_tasks = {}, {}, {}, {}
    total_xml = 0
    attempted_xml = 0
    collided_xml = set()

    def finish():
        validation = validate_receipt(json.dumps(receipt), artifacts, xml_bytes, policy, prior_tasks)
        validation["errors"] = sorted(set(validation["errors"]) | issues)
        if hard or validation["gateStatus"] == "FAIL":
            validation["gateStatus"] = "FAIL"
        elif issues or validation["gateStatus"] == "INCOMPLETE":
            validation["gateStatus"] = "INCOMPLETE"
        return {"receipt": receipt, "validation": validation, "collectionIssues": sorted(issues)}

    try:
        plan = _plan(trusted_plan)
    except _Issue as error:
        record(error)
        return finish()
    for key in ("checkoutSha", "startUtc", "endUtc"):
        receipt[key] = plan[key]
    policy.update({task_id: {"variant": spec["variant"], "allowNoSource": spec["allowNoSource"]}
                   for task_id, spec in plan["tasks"].items()})

    # Prior XML is independently supplied; never fabricate a prior ledger from current observations.
    try:
        _check(type(trusted_prior) is dict and trusted_prior.keys() == {"tasks", "xmlBytes"}
               and type(trusted_prior["tasks"]) is dict and type(trusted_prior["xmlBytes"]) is dict
               and len(trusted_prior["tasks"]) <= MAX_ENTRIES and len(trusted_prior["xmlBytes"]) <= MAX_ENTRIES,
               "PRIOR_EVIDENCE_INVALID")
        prior_tasks = _freeze_prior(trusted_prior["tasks"])
        for key, raw in trusted_prior["xmlBytes"].items():
            try:
                _check(_identifier(key), "PRIOR_EVIDENCE_INVALID")
                data = _snapshot(raw, MAX_XML, "PRIOR_XML_BYTES_MISSING", "PRIOR_EVIDENCE_INVALID")
                _check(total_xml + len(data) <= MAX_XML_TOTAL, "XML_TOTAL_TOO_LARGE")
                xml_bytes[key] = data
                total_xml += len(data)
            except _Issue as error:
                record(error)
    except _Issue as error:
        record(error)

    receipt_size = _json_size(receipt)
    for artifact_id in ARTIFACTS:
        try:
            try:
                raw = read_artifact(artifact_id)
            except Exception:
                raise _Issue("ARTIFACT_OBSERVATION_MISSING", True) from None
            snapshot = _snapshot(raw, MAX_SNAPSHOT, "ARTIFACT_OBSERVATION_MISSING", "ARTIFACT_SNAPSHOT_INVALID")
            _check(bool(snapshot), "ARTIFACT_SNAPSHOT_INVALID")
            try:
                observed = inspect_sdk(artifact_id, snapshot)
            except Exception:
                raise _Issue("SDK_OUTPUT_MISSING", True) from None
            item = _artifact(artifact_id, snapshot, observed)
            receipt_size = _append_receipt_item(receipt["artifacts"], item, receipt_size)
            artifacts[artifact_id] = snapshot
        except _Issue as error:
            record(error)

    stop_suffix = False
    for task_id, spec in plan["tasks"].items():
        if stop_suffix:
            break
        try:
            try:
                observed = read_task(task_id)
            except Exception:
                raise _Issue("TASK_OBSERVATION_MISSING", True) from None
            _check(observed is not None, "TASK_OBSERVATION_MISSING", True)
            _check(type(observed) is dict and observed.keys() == OBSERVED_TASK_KEYS,
                   "TASK_OBSERVATION_INVALID")
            _check(observed["variant"] == spec["variant"], "TASK_VARIANT_UNBOUND")
            _check(_hex(observed["inputSha256"], HEX64)
                   and observed["inputSha256"].lower() == spec["inputSha256"].lower(), "TASK_INPUT_UNBOUND")
            outcome, entries = observed["outcome"], observed["xml"]
            _check(type(outcome) is str and outcome in ("EXECUTED", "UP_TO_DATE", "NO_SOURCE", "NOT_RUN")
                   and type(entries) is list and len(entries) <= MAX_ENTRIES, "TASK_OBSERVATION_INVALID")
            item = {"taskId": task_id, "variant": observed["variant"], "outcome": outcome,
                    "inputSha256": observed["inputSha256"].lower(), "xml": []}
            # Admit task metadata before any sibling XML; a later size limit
            # cannot discard the already admitted prefix or known test failure.
            receipt_size = _append_receipt_item(receipt["tasks"], item, receipt_size)
            for entry in entries:
                if attempted_xml >= MAX_XML_ENTRIES:
                    record(_Issue("XML_ENTRY_LIMIT"))
                    stop_suffix = True
                    break
                attempted_xml += 1
                try:
                    _check(type(entry) is dict and entry.keys() == OBSERVED_XML_KEYS
                           and _identifier(entry["fileId"]), "TASK_XML_METADATA_INVALID")
                    file_id = entry["fileId"]
                    stamp = entry["lastWriteUtc"]
                    try:
                        _instant(stamp)
                    except _Issue:
                        raise _Issue("TASK_XML_METADATA_INVALID") from None
                    data = _snapshot(entry["bytes"], MAX_XML, "TASK_XML_BYTES_MISSING", "TASK_XML_BYTES_INVALID")
                    digest = _sha(data)
                    meta = {"fileId": file_id, "sha256": digest, "lastWriteUtc": stamp}
                    receipt_size = _append_receipt_item(item["xml"], meta, receipt_size)
                    if file_id in xml_bytes or file_id in collided_xml:
                        # Keep duplicate metadata for the validator to reject, and remove
                        # ambiguous bytes entirely, including collisions with prior XML.
                        record(_Issue("XML_ID_COLLISION"))
                        collided_xml.add(file_id)
                        xml_bytes.pop(file_id, None)
                        continue
                    _check(total_xml + len(data) <= MAX_XML_TOTAL, "XML_TOTAL_TOO_LARGE")
                    xml_bytes[file_id] = data
                    total_xml += len(data)
                except _Issue as error:
                    record(error)
                    if error.code == "RECEIPT_METADATA_LIMIT":
                        stop_suffix = True
                        break
        except _Issue as error:
            record(error)
            if error.code == "RECEIPT_METADATA_LIMIT":
                stop_suffix = True

    return finish()
