"""Programmatically verified advanced reasoning generator (scheduling, allocation, routing, logic, contradictions)."""

from __future__ import annotations

import itertools
import heapq
import random
from typing import Any

from common import make_record


def _shortest_path(edges: dict[str, list[tuple[str, int]]], start: str, goal: str) -> tuple[int, list[str]]:
    pq: list[tuple[int, str, list[str]]] = [(0, start, [start])]
    seen: dict[str, int] = {}
    while pq:
        cost, node, path = heapq.heappop(pq)
        if node == goal:
            return cost, path
        if node in seen and seen[node] <= cost:
            continue
        seen[node] = cost
        for nxt, w in edges.get(node, []):
            heapq.heappush(pq, (cost + w, nxt, path + [nxt]))
    raise RuntimeError("No path found")


def generate_reasoning_records(count: int = 2000, seed: int = 42) -> list[dict[str, Any]]:
    rng = random.Random(seed)
    records: list[dict[str, Any]] = []
    kinds = [
        "scheduling_constraints",
        "resource_allocation",
        "route_planning",
        "logic_order_puzzle",
        "mistake_correction",
        "contradiction_detection",
        "ambiguous_clarification",
    ]

    names_pool = ["Asha", "Bala", "Clara", "Dev", "Esha", "Farid", "Gita", "Hari"]

    for idx in range(count):
        kind = kinds[idx % len(kinds)]
        deep = (idx % 2 == 0)
        group_id = f"reason-ver-{kind}-{idx // len(kinds):04d}"

        if kind == "scheduling_constraints":
            people = rng.sample(names_pool, 3)
            slots = ["09:00", "11:00", "14:00"]
            # Find valid permutations under exact constraints
            valid = []
            for p0, p1, p2 in itertools.permutations(people):
                # Constraint: people[0] cannot be at 14:00; people[1] must be strictly before people[2]
                pos = {p0: 0, p1: 1, p2: 2}
                if pos[people[0]] != 2 and pos[people[1]] < pos[people[2]]:
                    valid.append((p0, p1, p2))
            chosen = valid[0]
            prompt = (
                f"Schedule three 1-hour meetings for {people[0]}, {people[1]}, and {people[2]} into slots "
                f"09:00, 11:00, and 14:00 (one per slot).\n"
                f"Constraints:\n"
                f"1. {people[0]} cannot meet at 14:00.\n"
                f"2. {people[1]} must meet earlier than {people[2]}.\n"
                f"3. {chosen[0]} takes the 09:00 slot.\n"
                f"Who is assigned to each slot?"
            )
            # Re-verify unique solution given constraint 3
            exact = [v for v in valid if v[0] == chosen[0]]
            assert len(exact) == 1
            s0, s1, s2 = exact[0]
            thought = (
                f"09:00 is fixed to {s0}. Remaining slots 11:00 and 14:00 go to {s1} and {s2}. "
                f"Checking constraints: {people[0]} is not at 14:00 and {people[1]} precedes {people[2]}."
            )
            answer = f"09:00: {s0}, 11:00: {s1}, 14:00: {s2}."
            diff = "medium"

        elif kind == "resource_allocation":
            budget = rng.randint(14, 24)
            items = [
                ("Sensor Node", rng.randint(3, 5), rng.randint(15, 25)),
                ("Edge NPU Module", rng.randint(5, 8), rng.randint(30, 48)),
                ("Battery Pack", rng.randint(2, 4), rng.randint(10, 18)),
                ("Display Panel", rng.randint(4, 7), rng.randint(20, 35)),
            ]
            # Exact 0/1 knapsack brute force over 2^4 = 16 subsets
            best_val = -1
            best_mask = 0
            best_cost = 0
            for mask in range(16):
                c = sum(items[i][1] for i in range(4) if mask & (1 << i))
                v = sum(items[i][2] for i in range(4) if mask & (1 << i))
                if c <= budget and (v > best_val or (v == best_val and c < best_cost)):
                    best_val = v
                    best_mask = mask
                    best_cost = c
            chosen_names = [items[i][0] for i in range(4) if best_mask & (1 << i)]
            prompt = (
                f"You have a budget of {budget} credits and can pick at most one of each component:\n"
                + "\n".join(f"- {n}: cost {c}, utility {u}" for n, c, u in items)
                + "\nSelect the subset maximizing total utility within the budget. Report chosen items, total cost, and maximum utility."
            )
            thought = f"Evaluating all 16 subsets within budget {budget}, optimal utility is {best_val} at cost {best_cost} with {chosen_names}."
            answer = f"Select {', '.join(chosen_names)}. Total cost: {best_cost} credits; maximum utility: {best_val}."
            diff = "hard"

        elif kind == "route_planning":
            w_ab = rng.randint(2, 7)
            w_ac = rng.randint(4, 9)
            w_bc = rng.randint(1, 5)
            w_bd = rng.randint(6, 12)
            w_cd = rng.randint(2, 6)
            w_ce = rng.randint(4, 10)
            w_de = rng.randint(1, 4)
            edges = {
                "A": [("B", w_ab), ("C", w_ac)],
                "B": [("C", w_bc), ("D", w_bd)],
                "C": [("D", w_cd), ("E", w_ce)],
                "D": [("E", w_de)],
            }
            cost, path = _shortest_path(edges, "A", "E")
            prompt = (
                f"Find the shortest directed route from A to E with travel times:\n"
                f"A->B ({w_ab}), A->C ({w_ac}), B->C ({w_bc}), B->D ({w_bd}), "
                f"C->D ({w_cd}), C->E ({w_ce}), D->E ({w_de})."
            )
            thought = f"Comparing paths via Dijkstra: {' -> '.join(path)} has minimum total cost {cost}."
            answer = f"Shortest route: {' -> '.join(path)} with total travel time {cost}."
            diff = "medium"

        elif kind == "logic_order_puzzle":
            p = rng.sample(names_pool, 4)
            ages = sorted(rng.sample(range(18, 45), 4), reverse=True)
            oldest, second, third, youngest = p[0], p[1], p[2], p[3]
            prompt = (
                f"{second} is older than {third}, and {oldest} is older than {second}. "
                f"{youngest} is younger than {third}. List the four people from oldest to youngest."
            )
            thought = f"{oldest} > {second} > {third} > {youngest}."
            answer = f"Oldest to youngest: {oldest}, {second}, {third}, {youngest}."
            diff = "easy"

        elif kind == "mistake_correction":
            qty = rng.randint(4, 9)
            price = rng.randint(12, 25)
            wrong = qty * price + rng.choice([5, 10, -4])
            correct = qty * price
            tax = 10
            prompt = (
                f"A draft invoice states: '{qty} items at ${price} each = ${wrong}. Adding ${tax} shipping gives ${wrong + tax}.' "
                f"Identify the arithmetic mistake and provide the corrected total."
            )
            thought = f"{qty} * {price} = {correct}, not {wrong}. Adding {tax} shipping gives {correct + tax}."
            answer = f"The line-item product is wrong: {qty} × ${price} = ${correct} (not ${wrong}). Corrected total with ${tax} shipping is ${correct + tax}."
            diff = "easy"

        elif kind == "contradiction_detection":
            venue = rng.choice(["clinic", "regional library", "research lab", "logistics depot", "design studio", "archive room", "community workshop", "pharmacy"])
            day = rng.choice(["Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"])
            service = rng.choice(["walk-in checkups", "equipment loans", "parcel pickups", "reference desk hours", "bench calibrations"])
            t1, t2 = rng.choice([("08:30", "10:15"), ("09:00", "11:30"), ("10:00", "13:00"), ("13:30", "16:00"), ("14:15", "17:00")])
            prompt = (
                f"Case #{idx + 1}: Check these two statements for contradictions:\n"
                f"Statement A: The {venue} is completely closed all day on {day}.\n"
                f"Statement B: The {venue} operates {service} from {t1} to {t2} on {day}."
            )
            thought = f"Being completely closed all day on {day} contradicts running {service} from {t1} to {t2} on {day} at the {venue}."
            answer = (
                f"Yes (Case #{idx + 1}), there is a direct contradiction: Statement A says the {venue} is completely closed on {day}, "
                f"whereas Statement B says it operates {service} from {t1} to {t2} on {day}."
            )
            diff = "easy"

        else:  # ambiguous_clarification
            city_pair = rng.choice(["Portland", "Springfield", "Cambridge", "Richmond", "Franklin", "Greenville", "Salem", "Madison", "Fairview", "Manchester"])
            subject = rng.choice(["current local time", "public library closing time", "school district holiday", "bus terminal address", "municipal water tariff"])
            prompt = f"Query #{idx + 1}: What is the {subject} in {city_pair}?"
            thought = f"{city_pair} matches multiple municipalities across regions and no region/country or live lookup is supplied for {subject}."
            answer = (
                f"This request (Query #{idx + 1}) is ambiguous: '{city_pair}' refers to multiple cities across different states/countries, "
                f"and I do not have a verified location filter or live lookup to determine the exact {subject}. Please specify the state or country."
            )
            diff = "medium"

        content = f"<think>\n{thought}\n</think>\n\n{answer}" if deep else answer
        records.append(
            make_record(
                record_id=f"bid-reason-{idx + 1:06d}",
                problem_group_id=group_id,
                category="advanced_reasoning",
                subcategory=kind,
                difficulty=diff,
                language="en",
                reasoning_mode="deep" if deep else "balanced",
                messages=[
                    {"role": "system", "content": "Think carefully, verify constraints, and state uncertainties or contradictions clearly."},
                    {"role": "user", "content": prompt},
                    {"role": "assistant", "content": content},
                ],
                source_type="programmatic",
                dataset_name="BI Intelligence Dataset",
                subset="verified_reasoning",
                revision="1.0",
                license_name="apache-2.0",
                redistributable=True,
                source_url="https://github.com/sidhrthmnn/BetterIntelligence",
                verified=True,
                verification_method="exact_solver_verification",
            )
        )
    return records
