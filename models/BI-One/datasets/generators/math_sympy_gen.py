"""Programmatically verified Mathematics & Science generator using SymPy."""

from __future__ import annotations

import math
import random
from typing import Any
import sympy as sp

from common import make_record


def _format_answer(thought: str, answer: str, deep: bool) -> tuple[str, str]:
    if deep:
        return f"<think>\n{thought}\n</think>\n\n{answer}", "deep"
    return answer, "balanced"


def generate_math_science_records(count: int = 1300, seed: int = 42) -> list[dict[str, Any]]:
    rng = random.Random(seed)
    records: list[dict[str, Any]] = []
    x, y = sp.symbols("x y", real=True)

    generators = [
        "arithmetic_word",
        "linear_equation",
        "quadratic_equation",
        "system_2x2",
        "geometry_area_volume",
        "probability_combinatorics",
        "statistics_summary",
        "calculus_deriv_integral",
        "physics_science_formula",
    ]

    for idx in range(count):
        kind = generators[idx % len(generators)]
        deep = (idx % 3 == 0)
        group_id = f"math-sympy-{kind}-{idx // len(generators):04d}"

        if kind == "arithmetic_word":
            a = rng.randint(12, 95)
            b = rng.randint(3, 19)
            c = rng.randint(5, 40)
            discount = rng.choice([10, 15, 20, 25])
            total_expr = sp.Rational(a * b * (100 - discount), 100) + c
            val = float(total_expr)
            val_str = str(int(total_expr)) if total_expr.is_integer else f"{val:.2f}"
            prompt = (
                f"A school buys {a} notebooks at {b} rupees each, receives a {discount}% discount "
                f"on the notebooks, and pays {c} rupees for delivery. What is the exact final cost?"
            )
            thought = (
                f"Base cost = {a} * {b} = {a * b}. "
                f"After {discount}% discount: {a * b} * {100 - discount}/100 = {sp.Rational(a * b * (100 - discount), 100)}. "
                f"Adding delivery {c} gives {val_str}."
            )
            answer = f"The final cost is {val_str} rupees."
            diff = "easy"
            subcat = "arithmetic"

        elif kind == "linear_equation":
            m = rng.choice([2, 3, 4, 5, 6, 7, -3, -4])
            sol = rng.randint(-15, 20)
            k = rng.randint(-20, 20)
            rhs = m * sol + k
            expr = sp.Eq(m * x + k, rhs)
            solved = sp.solve(expr, x)
            assert len(solved) == 1 and solved[0] == sol
            prompt = f"Solve for x: {m}x {'+' if k >= 0 else '-'} {abs(k)} = {rhs}"
            thought = f"{m}x = {rhs} - ({k}) = {rhs - k}. Dividing by {m} gives x = {sol}."
            answer = f"x = {sol}"
            diff = "easy"
            subcat = "algebra_linear"

        elif kind == "quadratic_equation":
            r1 = rng.randint(-9, 9)
            r2 = rng.randint(-9, 9)
            while r1 == r2:
                r2 = rng.randint(-9, 9)
            poly = sp.expand((x - r1) * (x - r2))
            roots = sorted(sp.solve(poly, x))
            assert roots == sorted([r1, r2])
            prompt = f"Find all real roots of the equation: {sp.sstr(poly).replace('**', '^').replace('*', '')} = 0"
            thought = f"Factoring gives (x - ({r1}))(x - ({r2})) = 0, verified by SymPy: roots are {roots[0]} and {roots[1]}."
            answer = f"The real roots are x = {roots[0]} and x = {roots[1]}."
            diff = "medium"
            subcat = "algebra_quadratic"

        elif kind == "system_2x2":
            sx = rng.randint(-8, 10)
            sy = rng.randint(-8, 10)
            a1, b1 = rng.randint(1, 5), rng.randint(1, 5)
            a2, b2 = rng.randint(1, 5), rng.randint(-5, -1)
            c1 = a1 * sx + b1 * sy
            c2 = a2 * sx + b2 * sy
            sol_map = sp.solve([sp.Eq(a1 * x + b1 * y, c1), sp.Eq(a2 * x + b2 * y, c2)], (x, y))
            assert sol_map[x] == sx and sol_map[y] == sy
            prompt = (
                f"Solve the system of linear equations:\n"
                f"1) {a1}x + {b1}y = {c1}\n"
                f"2) {a2}x - {abs(b2)}y = {c2}"
            )
            thought = f"Eliminating y or substituting yields unique solution x = {sx}, y = {sy}."
            answer = f"x = {sx}, y = {sy}"
            diff = "medium"
            subcat = "linear_systems"

        elif kind == "geometry_area_volume":
            r = rng.randint(2, 14)
            h = rng.randint(3, 18)
            if idx % 2 == 0:
                vol = sp.Rational(1, 3) * sp.pi * r**2 * h
                prompt = f"Find the exact volume (in terms of pi) of a right circular cone with radius {r} cm and height {h} cm."
                thought = f"V = (1/3) * pi * r^2 * h = (1/3) * pi * {r}^2 * {h} = {vol}."
                answer = f"Exact volume = {sp.pretty(vol, use_unicode=False).replace(chr(10), ' ')} cm^3 ({vol} cm^3)."
            else:
                leg1 = rng.choice([3, 5, 6, 8, 9, 12])
                leg2 = rng.choice([4, 12, 8, 15, 12, 16])
                hyp = sp.sqrt(leg1**2 + leg2**2)
                area = sp.Rational(leg1 * leg2, 2)
                prompt = f"A right triangle has legs {leg1} cm and {leg2} cm. Find its hypotenuse and area."
                thought = f"c = sqrt({leg1}^2 + {leg2}^2) = {hyp}. Area = ({leg1} * {leg2}) / 2 = {area}."
                answer = f"Hypotenuse = {hyp} cm, Area = {area} cm^2."
            diff = "medium"
            subcat = "geometry"

        elif kind == "probability_combinatorics":
            red = rng.randint(3, 8)
            blue = rng.randint(3, 8)
            total = red + blue
            prob = sp.Rational(sp.binomial(red, 2), sp.binomial(total, 2))
            prompt = (
                f"A bag has {red} red marbles and {blue} blue marbles. Two marbles are drawn without replacement. "
                f"What is the exact probability as a simplified fraction that both are red?"
            )
            thought = f"C({red}, 2) / C({total}, 2) = {sp.binomial(red, 2)} / {sp.binomial(total, 2)} = {prob}."
            answer = f"The exact probability is {prob}."
            diff = "medium"
            subcat = "probability"

        elif kind == "statistics_summary":
            nums = sorted(rng.randint(10, 99) for _ in range(7))
            mean_val = sp.Rational(sum(nums), len(nums))
            median_val = nums[len(nums) // 2]
            prompt = f"Compute the exact mean (as a simplified fraction) and median of this dataset: {nums}"
            thought = f"Sum = {sum(nums)}, count = {len(nums)}, mean = {mean_val}. Sorted middle value (4th of 7) = {median_val}."
            answer = f"Mean = {mean_val} (approx {float(mean_val):.2f}), Median = {median_val}."
            diff = "easy"
            subcat = "statistics"

        elif kind == "calculus_deriv_integral":
            a = rng.randint(1, 6)
            b = rng.randint(1, 9)
            c = rng.randint(1, 9)
            f_expr = a * x**2 + b * x + c
            if idx % 2 == 0:
                deriv = sp.diff(f_expr, x)
                x0 = rng.randint(1, 5)
                slope = deriv.subs(x, x0)
                prompt = f"Differentiate f(x) = {a}x^2 + {b}x + {c} and evaluate f'({x0})."
                thought = f"f'(x) = {deriv}. At x = {x0}, f'({x0}) = {slope}."
                answer = f"f'(x) = {deriv}, and f'({x0}) = {slope}."
            else:
                upper = rng.randint(2, 5)
                integral = sp.integrate(f_expr, (x, 0, upper))
                prompt = f"Evaluate the definite integral of ({a}x^2 + {b}x + {c}) dx from x = 0 to x = {upper}."
                thought = f"Antiderivative is {sp.integrate(f_expr, x)}. Evaluating from 0 to {upper} yields {integral}."
                answer = f"The definite integral equals {integral}."
            diff = "hard"
            subcat = "calculus"

        else:  # physics_science_formula
            mass = rng.randint(2, 25)
            v_init = rng.randint(0, 10)
            accel = rng.randint(2, 8)
            t = rng.randint(2, 9)
            v_final = v_init + accel * t
            ke = sp.Rational(1, 2) * mass * v_final**2
            prompt = (
                f"A {mass} kg cart starts at {v_init} m/s and accelerates uniformly at {accel} m/s^2 "
                f"for {t} seconds. Find its final speed and kinetic energy at t = {t} s."
            )
            thought = f"v = {v_init} + {accel}*{t} = {v_final} m/s. KE = 0.5 * {mass} * {v_final}^2 = {ke} J."
            answer = f"Final speed = {v_final} m/s; kinetic energy = {ke} J."
            diff = "medium"
            subcat = "physics"

        content, mode = _format_answer(thought, answer, deep)
        records.append(
            make_record(
                record_id=f"bid-math-{idx + 1:06d}",
                problem_group_id=group_id,
                category="mathematics_science",
                subcategory=subcat,
                difficulty=diff,
                language="en",
                reasoning_mode=mode,
                messages=[
                    {"role": "system", "content": "Solve mathematics and science problems accurately and concisely."},
                    {"role": "user", "content": prompt},
                    {"role": "assistant", "content": content},
                ],
                source_type="programmatic",
                dataset_name="BI Intelligence Dataset",
                subset="sympy_math_science",
                revision="1.0",
                license_name="apache-2.0",
                redistributable=True,
                source_url="https://github.com/sidhrthmnn/BetterIntelligence",
                verified=True,
                verification_method="sympy_exact_check",
            )
        )
    return records
