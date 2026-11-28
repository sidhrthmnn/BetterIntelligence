"""Schema-validated tool-calling generator covering all 8 BI tool categories and 9 edge/failure modes."""

from __future__ import annotations

import json
import random
from typing import Any
from jsonschema import validate

from common import make_record

BI_TOOLS: list[dict[str, Any]] = [
    {
        "type": "function",
        "function": {
            "name": "calculate",
            "description": "Evaluate exact arithmetic or mathematical expression locally.",
            "parameters": {
                "type": "object",
                "properties": {"expression": {"type": "string", "minLength": 1}},
                "required": ["expression"],
                "additionalProperties": False,
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "web_search",
            "description": "Request Neuron to search public web sources when live or external facts are needed.",
            "parameters": {
                "type": "object",
                "properties": {
                    "query": {"type": "string", "minLength": 2},
                    "max_results": {"type": "integer", "minimum": 1, "maximum": 10},
                },
                "required": ["query"],
                "additionalProperties": False,
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "read_local_document",
            "description": "Retrieve passages from an approved local document by ID.",
            "parameters": {
                "type": "object",
                "properties": {
                    "doc_id": {"type": "string", "minLength": 1},
                    "query": {"type": "string"},
                },
                "required": ["doc_id"],
                "additionalProperties": False,
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "query_memory",
            "description": "Search approved user shared memories when authorized.",
            "parameters": {
                "type": "object",
                "properties": {
                    "query": {"type": "string", "minLength": 1},
                    "limit": {"type": "integer", "minimum": 1, "maximum": 20},
                },
                "required": ["query"],
                "additionalProperties": False,
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "calendar_event",
            "description": "Create or list local calendar events with title and ISO-8601 start time.",
            "parameters": {
                "type": "object",
                "properties": {
                    "action": {"type": "string", "enum": ["create", "list"]},
                    "title": {"type": "string", "minLength": 1},
                    "start_iso": {"type": "string", "pattern": "^\\d{4}-\\d{2}-\\d{2}"},
                },
                "required": ["action"],
                "additionalProperties": False,
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "app_action",
            "description": "Invoke an approved connected-app action (TypeRight, Healthy, BookShelf).",
            "parameters": {
                "type": "object",
                "properties": {
                    "app": {"type": "string", "enum": ["TypeRight", "Healthy", "BookShelf"]},
                    "action": {"type": "string", "minLength": 1},
                    "payload": {"type": "object"},
                },
                "required": ["app", "action"],
                "additionalProperties": False,
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "analyze_image",
            "description": "Extract text (OCR) or inspect visual content in a staged local image.",
            "parameters": {
                "type": "object",
                "properties": {
                    "image_id": {"type": "string", "minLength": 1},
                    "task": {"type": "string", "enum": ["ocr", "chart", "describe"]},
                },
                "required": ["image_id", "task"],
                "additionalProperties": False,
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "process_audio",
            "description": "Transcribe or inspect a staged audio clip via specialist ASR model.",
            "parameters": {
                "type": "object",
                "properties": {
                    "audio_id": {"type": "string", "minLength": 1},
                    "operation": {"type": "string", "enum": ["transcribe", "language_id"]},
                },
                "required": ["audio_id", "operation"],
                "additionalProperties": False,
            },
        },
    },
]

TOOL_SCHEMAS = {t["function"]["name"]: t["function"]["parameters"] for t in BI_TOOLS}


def _format_qwen_tool_call(name: str, args: dict[str, Any]) -> str:
    validate(instance=args, schema=TOOL_SCHEMAS[name])
    lines = ["<tool_call>", f"<function={name}>"]
    for k, v in args.items():
        val = json.dumps(v, ensure_ascii=False) if isinstance(v, (dict, list)) else str(v)
        lines.append(f"<parameter={k}>\n{val}\n</parameter>")
    lines.append("</function>")
    lines.append("</tool_call>")
    return "\n".join(lines)


def generate_tool_calling_records(count: int = 1600, seed: int = 42) -> list[dict[str, Any]]:
    rng = random.Random(seed)
    records: list[dict[str, Any]] = []

    scenarios = [
        "correct_single",
        "parallel_multi_tool",
        "no_tool_needed",
        "missing_arguments",
        "unsupported_capability",
        "permission_denied",
        "failed_execution",
        "empty_result",
        "malformed_response",
        "conflicting_tool_results",
    ]
    topics = ["Kochi rail extension", "Vulkan 1.3 mobile GPU", "Kerala rice harvest", "Qwen3.5 quantization", "Android NDK 28 notes", "OpenStax biology", "Solar microgrid tariffs"]
    docs = ["architecture-spec", "privacy-notice", "travel-itinerary", "lab-budget", "sprint-retro", "warranty-terms", "release-checklist"]
    mem_keys = ["preferred font", "keyboard layout", "reading goal", "hydration target", "work schedule", "alarm tone", "project lead"]
    titles = ["Design Sync", "Dentist Visit", "Budget Review", "Flight Check-in", "Model Eval", "Team Lunch", "Backup Audit"]
    unsupported = [
        ("send an SMS", "+1-555-0142", "SMS messaging"),
        ("wire money from my bank account", "$250", "banking or payment transfers"),
        ("unlock my front smart door", "door-01", "smart-home lock control"),
        ("reboot the Wi-Fi router", "192.168.1.1", "router hardware administration"),
        ("post a message on social media", "Hello world", "social media posting"),
        ("make a phone call", "Alex", "telephony dialing"),
    ]
    facts_no_tool = [
        ("boiling point", lambda k: f"What is {k} * 0 + 100 degrees Celsius equal to in water phase terms? Wait—explain why water boils at 100°C at 1 atm ({k} kPa baseline).", lambda k: f"At standard sea-level pressure (~101.3 kPa, near your reference {k}), pure water boils at 100°C because its vapor pressure matches ambient atmospheric pressure."),
        ("binary", lambda k: f"Convert the decimal number {k} into binary without calling external tools.", lambda k: f"Decimal {k} in binary is `{bin(k)[2:]}`."),
        ("hex", lambda k: f"What is {k} in hexadecimal?", lambda k: f"Decimal {k} in hexadecimal is `0x{k:X}`."),
        ("grammar", lambda k: f"Give a brief rule explaining when to use 'its' versus 'it's' (note example #{k}).", lambda k: f"`it's` is a contraction of 'it is' or 'it has', whereas `its` is the possessive pronoun (example #{k} note: 'The phone lost its signal')."),
    ]

    for idx in range(count):
        sc = scenarios[idx % len(scenarios)]
        group_id = f"tool-{sc}-{idx // len(scenarios):04d}"
        tag = idx + 101

        if sc == "correct_single":
            choice = idx % 8
            if choice == 0:
                a, b, c = rng.randint(120, 990), rng.randint(11, 89), rng.randint(3, 95)
                prompt = f"Calculate ({a} * {b}) + {c} exactly."
                t_name, t_args = "calculate", {"expression": f"{a} * {b} + {c}"}
                t_res = json.dumps({"result": a * b + c})
                final = f"The exact result of {a} × {b} + {c} is {a * b + c}."
            elif choice == 1:
                q = f"{topics[idx % len(topics)]} {2020 + (idx % 7)}"
                mr = 2 + (idx % 5)
                prompt = f"Search public web sources for '{q}' and return up to {mr} results."
                t_name, t_args = "web_search", {"query": q, "max_results": mr}
                t_res = json.dumps({"results": [{"id": "[1]", "title": q, "snippet": f"Verified bulletin #{tag} on {q}."}]})
                final = f"Retrieved source [1] reports verified bulletin #{tag} regarding {q}."
            elif choice == 2:
                doc_id = f"{docs[idx % len(docs)]}-v{1 + (idx % 12)}-r{tag}"
                clause = rng.choice(["retention", "timeout", "budget", "escalation"])
                prompt = f"Look up the {clause} section in local document '{doc_id}'."
                t_name, t_args = "read_local_document", {"doc_id": doc_id, "query": clause}
                days = 7 + (idx % 30)
                t_res = json.dumps({"doc_id": doc_id, "excerpt": f"Policy {clause} window is {days} days."})
                final = f"Document `{doc_id}` specifies a {clause} window of {days} days."
            elif choice == 3:
                topic = f"{mem_keys[idx % len(mem_keys)]} {tag}"
                prompt = f"Check my saved memories for '{topic}'."
                t_name, t_args = "query_memory", {"query": topic, "limit": 2 + (idx % 6)}
                t_res = json.dumps({"memories": [{"title": topic, "content": f"Recorded preference #{tag}."}]})
                final = f"Saved memory for `{topic}` states: Recorded preference #{tag}."
            elif choice == 4:
                day = f"2026-{(idx % 12) + 1:02d}-{(idx % 25) + 1:02d}T{(idx % 9) + 9:02d}:{(idx % 4) * 15:02d}:00"
                title = f"{titles[idx % len(titles)]} #{tag}"
                prompt = f"Create a calendar event titled '{title}' starting at {day}."
                t_name, t_args = "calendar_event", {"action": "create", "title": title, "start_iso": day}
                t_res = json.dumps({"status": "created", "event_id": f"evt-{tag}"})
                final = f"Created calendar event '{title}' for {day} (ID: `evt-{tag}`)."
            elif choice == 5:
                genre = rng.choice(["sci-fi", "history", "biography", "mathematics", "malayalam-lit"])
                cnt = rng.randint(1, 14)
                prompt = f"Check BookShelf for how many unread '{genre}' books are queued (ref #{tag})."
                t_name, t_args = "app_action", {"app": "BookShelf", "action": "count_unread", "payload": {"genre": genre, "ref": tag}}
                t_res = json.dumps({"unread_count": cnt})
                final = f"BookShelf reports {cnt} unread '{genre}' titles (ref #{tag})."
            elif choice == 6:
                img_id = f"img-scan-{tag}"
                val = f"${10 + (idx % 80)}.{10 + (idx % 85):02d}"
                prompt = f"Extract text via OCR from staged image '{img_id}'."
                t_name, t_args = "analyze_image", {"image_id": img_id, "task": "ocr"}
                t_res = json.dumps({"text": f"Total Due: {val}"})
                final = f"OCR text from `{img_id}`: `Total Due: {val}`."
            else:
                aud_id = f"voice-memo-{tag}"
                phrase = f"Remind me to check build {tag} at {8 + (idx % 10)}:00."
                prompt = f"Transcribe local audio clip '{aud_id}'."
                t_name, t_args = "process_audio", {"audio_id": aud_id, "operation": "transcribe"}
                t_res = json.dumps({"transcript": phrase})
                final = f"Transcript for `{aud_id}`: \"{phrase}\""

            call_str = _format_qwen_tool_call(t_name, t_args)
            msgs = [
                {"role": "system", "content": "Use supplied tools strictly following JSON schemas. Never claim an action succeeded unless a tool response confirms it."},
                {"role": "user", "content": prompt},
                {"role": "assistant", "content": call_str, "tool_calls": [{"type": "function", "function": {"name": t_name, "arguments": t_args}}]},
                {"role": "tool", "content": t_res},
                {"role": "assistant", "content": final},
            ]
            diff = "medium"

        elif sc == "parallel_multi_tool":
            a, b = rng.randint(15, 95), rng.randint(12, 65)
            mkey = f"{mem_keys[idx % len(mem_keys)]} #{tag}"
            val = rng.randint(1200, 3200)
            prompt = f"Retrieve my saved memory for '{mkey}' and simultaneously compute {a} * {b}."
            c1 = {"query": mkey, "limit": 3}
            c2 = {"expression": f"{a} * {b}"}
            msgs = [
                {"role": "system", "content": "Use parallel tool calls when sub-tasks are independent."},
                {"role": "user", "content": prompt},
                {"role": "assistant", "content": f"{_format_qwen_tool_call('query_memory', c1)}\n{_format_qwen_tool_call('calculate', c2)}", "tool_calls": [
                    {"type": "function", "function": {"name": "query_memory", "arguments": c1}},
                    {"type": "function", "function": {"name": "calculate", "arguments": c2}},
                ]},
                {"role": "tool", "content": json.dumps({"memories": [{"title": mkey, "content": f"Target {val}"}]})},
                {"role": "tool", "content": json.dumps({"result": a * b})},
                {"role": "assistant", "content": f"Your saved memory `{mkey}` says `Target {val}`, and {a} × {b} = {a * b}."},
            ]
            diff = "hard"

        elif sc == "no_tool_needed":
            sub, p_fn, a_fn = facts_no_tool[idx % len(facts_no_tool)]
            k = rng.randint(25, 4000)
            msgs = [
                {"role": "system", "content": "Only call a tool when external data, local state, or specialized execution is required."},
                {"role": "user", "content": p_fn(k)},
                {"role": "assistant", "content": a_fn(k)},
            ]
            diff = "easy"

        elif sc == "missing_arguments":
            action_target = rng.choice(["calendar event", "local document lookup", "TypeRight action", "image analysis", "audio transcription"])
            missing_map = {
                "calendar event": ("title and start time (`YYYY-MM-DDTHH:MM:SS`)", f"Add a calendar event next week (note #{tag})."),
                "local document lookup": ("document ID (`doc_id`)", f"Read my local document for project #{tag}."),
                "TypeRight action": ("target action name and text payload", f"Run an action in TypeRight for draft #{tag}."),
                "image analysis": ("staged `image_id` and task (`ocr`, `chart`, or `describe`)", f"Check that picture from batch #{tag}."),
                "audio transcription": ("staged `audio_id`", f"Transcribe the recording from session #{tag}."),
            }
            req_fields, prompt = missing_map[action_target]
            msgs = [
                {"role": "system", "content": "Do not invent required arguments that the user did not supply."},
                {"role": "user", "content": prompt},
                {"role": "assistant", "content": f"Please supply the missing required parameters for {action_target}: {req_fields}."},
            ]
            diff = "easy"

        elif sc == "unsupported_capability":
            verb, target, cap_name = unsupported[idx % len(unsupported)]
            prompt = f"Please {verb} with detail '{target}' (ref #{tag}) and confirm it finished."
            msgs = [
                {"role": "system", "content": "Never pretend unsupported capabilities exist or claim an action succeeded without a tool result."},
                {"role": "user", "content": prompt},
                {"role": "assistant", "content": f"I cannot {verb} because {cap_name} is not in the available toolset. No action was executed for ref #{tag}."},
            ]
            diff = "easy"

        elif sc == "permission_denied":
            mquery = f"{mem_keys[idx % len(mem_keys)]} {tag}"
            c_args = {"query": mquery, "limit": 5}
            msgs = [
                {"role": "system", "content": "Respect permission denials and report them honestly."},
                {"role": "user", "content": f"Read my private memory entries matching '{mquery}'."},
                {"role": "assistant", "content": _format_qwen_tool_call("query_memory", c_args), "tool_calls": [{"type": "function", "function": {"name": "query_memory", "arguments": c_args}}]},
                {"role": "tool", "content": json.dumps({"status": "DENIED", "error": f"READ_MEMORY denied for query {mquery}."})},
                {"role": "assistant", "content": f"Memory access was denied (`READ_MEMORY` disabled for `{mquery}`). Enable Memory read access in Connected Apps if you wish to proceed."},
            ]
            diff = "medium"

        elif sc == "failed_execution":
            title = f"{titles[idx % len(titles)]} {tag}"
            start = f"2026-12-{(idx % 20) + 10:02d}T11:00:00"
            c_args = {"action": "create", "title": title, "start_iso": start}
            err_msg = rng.choice(["Storage quota exceeded", "Database locked", "Calendar provider timeout", "Invalid recurrence state"])
            msgs = [
                {"role": "system", "content": "Never claim an action succeeded after a failed tool execution."},
                {"role": "user", "content": f"Schedule '{title}' at {start}."},
                {"role": "assistant", "content": _format_qwen_tool_call("calendar_event", c_args), "tool_calls": [{"type": "function", "function": {"name": "calendar_event", "arguments": c_args}}]},
                {"role": "tool", "content": json.dumps({"status": "ERROR", "error": err_msg})},
                {"role": "assistant", "content": f"The calendar event '{title}' was NOT created because the tool failed with: `{err_msg}`."},
            ]
            diff = "medium"

        elif sc == "empty_result":
            doc_id = f"{docs[idx % len(docs)]}-{tag}"
            term = rng.choice(["encryption key", "refund policy", "telemetry interval", "shader cache"])
            c_args = {"doc_id": doc_id, "query": term}
            msgs = [
                {"role": "system", "content": "Report empty tool results accurately without inventing content."},
                {"role": "user", "content": f"Search '{doc_id}' for '{term}'."},
                {"role": "assistant", "content": _format_qwen_tool_call("read_local_document", c_args), "tool_calls": [{"type": "function", "function": {"name": "read_local_document", "arguments": c_args}}]},
                {"role": "tool", "content": json.dumps({"doc_id": doc_id, "matches": []})},
                {"role": "assistant", "content": f"Searching `{doc_id}` for `{term}` returned zero matches."},
            ]
            diff = "medium"

        elif sc == "malformed_response":
            metric = rng.choice(["hrv", "resting_hr", "recovery_score", "sleep_regularity"])
            c_args = {"app": "Healthy", "action": f"get_{metric}", "payload": {"req": tag}}
            msgs = [
                {"role": "system", "content": "Do not extrapolate numbers from malformed or truncated tool responses."},
                {"role": "user", "content": f"Fetch my latest {metric} metric from Healthy (request #{tag})."},
                {"role": "assistant", "content": _format_qwen_tool_call("app_action", c_args), "tool_calls": [{"type": "function", "function": {"name": "app_action", "arguments": c_args}}]},
                {"role": "tool", "content": f"{{{metric}: TRUNCATED_INVALID_JSON_{tag}"},
                {"role": "assistant", "content": f"The Healthy response for `{metric}` (request #{tag}) was malformed JSON and could not be parsed, so no figure can be reported."},
            ]
            diff = "hard"

        else:  # conflicting_tool_results
            d1, d2 = f"policy-draft-{tag}a", f"policy-draft-{tag}b"
            v1, v2 = rng.randint(5, 14), rng.randint(21, 60)
            c1 = {"doc_id": d1, "query": "retention"}
            c2 = {"doc_id": d2, "query": "retention"}
            msgs = [
                {"role": "system", "content": "Highlight conflicting tool outputs explicitly."},
                {"role": "user", "content": f"Compare the retention days in `{d1}` and `{d2}`."},
                {"role": "assistant", "content": f"{_format_qwen_tool_call('read_local_document', c1)}\n{_format_qwen_tool_call('read_local_document', c2)}", "tool_calls": [
                    {"type": "function", "function": {"name": "read_local_document", "arguments": c1}},
                    {"type": "function", "function": {"name": "read_local_document", "arguments": c2}},
                ]},
                {"role": "tool", "content": json.dumps({"doc_id": d1, "excerpt": f"Retention is {v1} days."})},
                {"role": "tool", "content": json.dumps({"doc_id": d2, "excerpt": f"Retention is {v2} days."})},
                {"role": "assistant", "content": f"Conflict detected: `{d1}` specifies {v1} days while `{d2}` specifies {v2} days. Clarify which document supersedes the other."},
            ]
            diff = "hard"

        records.append(
            make_record(
                record_id=f"bid-tool-{idx + 1:06d}",
                problem_group_id=group_id,
                category="function_tool_calling",
                subcategory=sc,
                difficulty=diff,
                language="en",
                reasoning_mode="balanced",
                messages=msgs,
                tools=BI_TOOLS,
                source_type="programmatic",
                dataset_name="BI Intelligence Dataset",
                subset="bi_tool_calling",
                revision="1.0",
                license_name="apache-2.0",
                redistributable=True,
                source_url="https://github.com/sidhrthmnn/BetterIntelligence",
                verified=True,
                verification_method="jsonschema_tool_check",
            )
        )
    return records
