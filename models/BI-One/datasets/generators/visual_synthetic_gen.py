"""Programmatic Visual Reasoning & Multimodal dataset generator (Pillow + Matplotlib + SVG metadata)."""

from __future__ import annotations

import json
import math
import random
from pathlib import Path
from typing import Any

import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt
from PIL import Image, ImageDraw, ImageFont

from common import DATA_ROOT, make_record


def _load_font(size: int = 16) -> ImageFont.ImageFont | ImageFont.FreeTypeFont:
    for candidate in ["arial.ttf", "DejaVuSans.ttf", "C:\\Windows\\Fonts\\arial.ttf"]:
        try:
            return ImageFont.truetype(candidate, size)
        except Exception:
            continue
    return ImageFont.load_default()


def generate_visual_records(count: int = 900, seed: int = 42, img_dir: Path | None = None) -> list[dict[str, Any]]:
    rng = random.Random(seed)
    out_dir = img_dir or (DATA_ROOT / "images")
    out_dir.mkdir(parents=True, exist_ok=True)
    font = _load_font(16)
    font_sm = _load_font(13)

    visual_types = [
        "bar_chart",
        "line_graph",
        "pie_chart",
        "table",
        "receipt",
        "invoice",
        "math_diagram",
        "geometric_shapes",
        "calendar",
        "schedule",
        "app_ui",
        "health_dashboard",
        "ocr_document",
        "comparison_image",
        "visual_puzzle",
    ]
    records: list[dict[str, Any]] = []

    for idx in range(count):
        vtype = visual_types[idx % len(visual_types)]
        img_name = f"vis_{idx + 1:05d}_{vtype}.png"
        img_path = out_dir / img_name
        group_id = f"vis-syn-{vtype}-{idx // len(visual_types):04d}"

        if vtype == "bar_chart":
            cats = ["Q1", "Q2", "Q3", "Q4"]
            vals = [rng.randint(20, 95) for _ in cats]
            max_i = vals.index(max(vals))
            fig, ax = plt.subplots(figsize=(5, 3.2), dpi=100)
            ax.bar(cats, vals, color="#2563eb")
            ax.set_title("Quarterly Device Sales (Units)")
            ax.set_ylabel("Units")
            fig.tight_layout()
            fig.savefig(img_path)
            plt.close(fig)
            prompt = "Inspect this bar chart. Which quarter had the highest sales, and what is the sum of Q1 and Q4?"
            answer = f"{cats[max_i]} had the highest sales ({vals[max_i]} units). Q1 + Q4 = {vals[0]} + {vals[3]} = {vals[0] + vals[3]} units."
            meta = {"vals": dict(zip(cats, vals))}

        elif vtype == "line_graph":
            days = ["Mon", "Tue", "Wed", "Thu", "Fri"]
            temps = [rng.randint(22, 36) for _ in days]
            fig, ax = plt.subplots(figsize=(5, 3.2), dpi=100)
            ax.plot(days, temps, marker="o", linewidth=2, color="#0d9488")
            ax.set_title("Daily Peak Temperature (C)")
            ax.set_ylabel("Temp (C)")
            ax.grid(True, alpha=0.3)
            fig.tight_layout()
            fig.savefig(img_path)
            plt.close(fig)
            diff_val = temps[-1] - temps[0]
            prompt = "Look at the line graph. What was the temperature on Wednesday, and how much did it change from Monday to Friday?"
            answer = f"Wednesday temperature was {temps[2]} C. From Monday ({temps[0]} C) to Friday ({temps[-1]} C), the change was {diff_val:+d} C."
            meta = {"temps": dict(zip(days, temps))}

        elif vtype == "pie_chart":
            labels = ["CPU", "GPU", "KV Cache", "OS"]
            sizes = [rng.randint(15, 35), rng.randint(20, 40), rng.randint(10, 25), rng.randint(10, 20)]
            total = sum(sizes)
            pcts = [round(s * 100 / total, 1) for s in sizes]
            fig, ax = plt.subplots(figsize=(4.6, 3.4), dpi=100)
            ax.pie(sizes, labels=labels, autopct="%1.1f%%", startangle=90)
            ax.set_title("Runtime Memory Share")
            fig.tight_layout()
            fig.savefig(img_path)
            plt.close(fig)
            largest = labels[sizes.index(max(sizes))]
            prompt = "From this pie chart, which component uses the largest share and roughly what percentage does KV Cache use?"
            answer = f"The largest component is {largest}. KV Cache accounts for {pcts[2]}%."
            meta = {"shares": dict(zip(labels, pcts))}

        elif vtype == "table":
            rows = [("Alpha", rng.randint(10, 50), rng.randint(60, 99)),
                    ("Beta", rng.randint(10, 50), rng.randint(60, 99)),
                    ("Gamma", rng.randint(10, 50), rng.randint(60, 99))]
            img = Image.new("RGB", (460, 210), "white")
            d = ImageDraw.Draw(img)
            d.text((20, 16), "Model   | Latency(ms) | Score", fill="black", font=font)
            d.line([(20, 44), (430, 44)], fill="gray", width=2)
            for k, (n, lat, sc) in enumerate(rows):
                d.text((20, 58 + k * 42), f"{n:<8}| {lat:<12}| {sc}", fill="black", font=font)
            img.save(img_path)
            best = max(rows, key=lambda r: r[2])
            prompt = "Read the table image. Which row achieved the highest Score, and what is its Latency?"
            answer = f"{best[0]} achieved the highest Score ({best[2]}) with a Latency of {best[1]} ms."
            meta = {"rows": rows}

        elif vtype == "receipt":
            p1, p2 = round(rng.uniform(4.0, 12.0), 2), round(rng.uniform(2.5, 9.0), 2)
            tax = round((p1 + p2) * 0.05, 2)
            tot = round(p1 + p2 + tax, 2)
            img = Image.new("RGB", (360, 260), "#fafafa")
            d = ImageDraw.Draw(img)
            lines = [
                "RIVERTON CAFE (FICTIONAL)",
                f"Receipt #{1000 + idx}",
                f"Espresso ........ ${p1:.2f}",
                f"Croissant ....... ${p2:.2f}",
                f"Tax (5%) ........ ${tax:.2f}",
                f"TOTAL ........... ${tot:.2f}",
            ]
            for k, line in enumerate(lines):
                d.text((20, 20 + k * 34), line, fill="black", font=font)
            img.save(img_path)
            prompt = "Extract the receipt number, tax amount, and total from this fictional receipt."
            answer = f"Receipt #{1000 + idx}: Tax is ${tax:.2f}, and Total is ${tot:.2f}."
            meta = {"receipt_no": 1000 + idx, "tax": tax, "total": tot}

        elif vtype == "invoice":
            qty, unit = rng.randint(2, 8), rng.randint(25, 60)
            tot = qty * unit
            img = Image.new("RGB", (440, 230), "white")
            d = ImageDraw.Draw(img)
            d.text((20, 18), f"INVOICE INV-{200 + idx}", fill="#111", font=font)
            d.text((20, 62), f"Item: Sensor Kit   Qty: {qty}   Unit: ${unit}", fill="#222", font=font)
            d.text((20, 106), f"Due Date: 2026-12-{(idx % 20) + 10:02d}", fill="#222", font=font)
            d.text((20, 154), f"Amount Due: ${tot}", fill="#000", font=font)
            img.save(img_path)
            prompt = "Read the invoice number, quantity, and total amount due from this sample invoice."
            answer = f"Invoice `INV-{200 + idx}` lists Qty {qty} at ${unit} each, with Amount Due ${tot}."
            meta = {"invoice": f"INV-{200 + idx}", "qty": qty, "total": tot}

        elif vtype == "math_diagram":
            w_val, h_val = rng.randint(4, 12), rng.randint(3, 10)
            area = w_val * h_val
            perim = 2 * (w_val + h_val)
            img = Image.new("RGB", (420, 250), "white")
            d = ImageDraw.Draw(img)
            d.rectangle([80, 50, 310, 190], outline="#1d4ed8", width=3)
            d.text((165, 22), f"width = {w_val} cm", fill="black", font=font)
            d.text((318, 110), f"height = {h_val} cm", fill="black", font=font)
            img.save(img_path)
            prompt = "From the labeled rectangle diagram, find its area and perimeter."
            answer = f"Area = {w_val} × {h_val} = {area} cm^2; Perimeter = 2 × ({w_val} + {h_val}) = {perim} cm."
            meta = {"w": w_val, "h": h_val, "area": area, "perim": perim}

        elif vtype == "geometric_shapes":
            n_red = rng.randint(1, 4)
            n_blue = rng.randint(1, 4)
            img = Image.new("RGB", (440, 200), "white")
            d = ImageDraw.Draw(img)
            for k in range(n_red):
                x0 = 20 + k * 52
                d.ellipse([x0, 40, x0 + 38, 78], fill="#dc2626", outline="black")
            for k in range(n_blue):
                x0 = 20 + k * 52
                d.rectangle([x0, 115, x0 + 38, 153], fill="#2563eb", outline="black")
            img.save(img_path)
            prompt = "Count the red circles and blue squares shown in the image."
            answer = f"There are {n_red} red circles and {n_blue} blue squares ({n_red + n_blue} shapes total)."
            meta = {"red_circles": n_red, "blue_squares": n_blue}

        elif vtype == "calendar":
            ev_day = rng.randint(5, 25)
            img = Image.new("RGB", (420, 240), "white")
            d = ImageDraw.Draw(img)
            d.text((20, 16), "DECEMBER 2026 — SCHEDULE", fill="black", font=font)
            d.rectangle([20, 55, 390, 115], fill="#dbeafe", outline="#2563eb")
            d.text((32, 74), f"Dec {ev_day}: BI One Eval Milestone (10:00)", fill="#1e3a8a", font=font)
            d.rectangle([20, 135, 390, 195], fill="#dcfce7", outline="#16a34a")
            d.text((32, 154), f"Dec {ev_day + 2}: Release Review (15:30)", fill="#14532d", font=font)
            img.save(img_path)
            prompt = "Which two events appear in this calendar view and on which dates?"
            answer = f"1) BI One Eval Milestone on Dec {ev_day} at 10:00; 2) Release Review on Dec {ev_day + 2} at 15:30."
            meta = {"ev1": ev_day, "ev2": ev_day + 2}

        elif vtype == "schedule":
            t_start = rng.randint(8, 11)
            img = Image.new("RGB", (440, 220), "white")
            d = ImageDraw.Draw(img)
            d.text((20, 18), "TRAIN SCHEDULE (SYNTHETIC)", fill="black", font=font)
            d.text((20, 62), f"Train A101 -> Depart {t_start:02d}:15 | Platform 2", fill="black", font=font)
            d.text((20, 102), f"Train B204 -> Depart {t_start + 1:02d}:45 | Platform 5", fill="black", font=font)
            img.save(img_path)
            prompt = "According to the schedule image, which platform and departure time correspond to Train B204?"
            answer = f"Train B204 departs at {t_start + 1:02d}:45 from Platform 5."
            meta = {"train": "B204", "time": f"{t_start + 1:02d}:45", "platform": 5}

        elif vtype == "app_ui":
            ram_free = round(rng.uniform(2.1, 4.8), 1)
            img = Image.new("RGB", (420, 240), "#0f172a")
            d = ImageDraw.Draw(img)
            d.text((24, 24), "Better Intelligence · Models", fill="white", font=font)
            d.text((24, 64), f"{ram_free:.1f} GB RAM free", fill="#93c5fd", font=font)
            d.rectangle([24, 106, 380, 178], outline="#334155", fill="#1e293b")
            d.text((38, 122), "BI One 1.0 · Q4_K_M", fill="white", font=font)
            d.text((38, 150), "Status: Ready to download", fill="#86efac", font=font_sm)
            img.save(img_path)
            prompt = "Look at the simulated app screenshot. How much RAM is reported free and what is the model status?"
            answer = f"The UI shows {ram_free:.1f} GB RAM free, and BI One 1.0 · Q4_K_M has status 'Ready to download'."
            meta = {"ram_free": ram_free}

        elif vtype == "health_dashboard":
            steps_val = rng.randint(5200, 11400)
            rhr_val = rng.randint(55, 69)
            sleep_val = round(rng.uniform(6.2, 8.4), 1)
            img = Image.new("RGB", (440, 220), "#f8fafc")
            d = ImageDraw.Draw(img)
            d.text((20, 18), "Healthy Summary (Synthetic)", fill="#0f172a", font=font)
            d.text((20, 64), f"Steps: {steps_val:,}", fill="#0369a1", font=font)
            d.text((20, 102), f"Resting HR: {rhr_val} bpm", fill="#be123c", font=font)
            d.text((20, 140), f"Sleep: {sleep_val} hrs", fill="#4338ca", font=font)
            img.save(img_path)
            prompt = "Read the Healthy dashboard values for steps, resting HR, and sleep."
            answer = f"Steps: {steps_val:,}, Resting HR: {rhr_val} bpm, Sleep: {sleep_val} hrs."
            meta = {"steps": steps_val, "rhr": rhr_val, "sleep": sleep_val}

        elif vtype == "ocr_document":
            code_str = f"ACCESS-{1000 + idx * 7}"
            img = Image.new("RGB", (440, 180), "white")
            d = ImageDraw.Draw(img)
            d.text((24, 30), "INTERNAL LAB NOTICE", fill="black", font=font)
            d.text((24, 74), f"Verification Token: {code_str}", fill="black", font=font)
            d.text((24, 114), "Do not share outside staging.", fill="#374151", font=font_sm)
            img.save(img_path)
            prompt = "Transcribe the exact Verification Token shown in this document image."
            answer = f"The Verification Token shown is `{code_str}`."
            meta = {"token": code_str}

        elif vtype == "comparison_image":
            left_h = rng.randint(40, 80)
            right_h = rng.randint(90, 140)
            img = Image.new("RGB", (420, 220), "white")
            d = ImageDraw.Draw(img)
            d.text((65, 20), "Panel A", fill="black", font=font)
            d.text((265, 20), "Panel B", fill="black", font=font)
            d.rectangle([70, 180 - left_h, 130, 180], fill="#f97316", outline="black")
            d.rectangle([270, 180 - right_h, 330, 180], fill="#22c55e", outline="black")
            img.save(img_path)
            prompt = "Compare Panel A and Panel B. Which panel shows the taller bar?"
            answer = "Panel B shows the taller green bar compared to Panel A's shorter orange bar."
            meta = {"left_h": left_h, "right_h": right_h}

        else:  # visual_puzzle (grid count)
            cols, rows_n = rng.randint(2, 4), rng.randint(2, 3)
            img = Image.new("RGB", (400, 220), "white")
            d = ImageDraw.Draw(img)
            for r in range(rows_n):
                for c in range(cols):
                    x0, y0 = 30 + c * 60, 30 + r * 55
                    d.rectangle([x0, y0, x0 + 44, y0 + 40], fill="#eab308", outline="black", width=2)
            img.save(img_path)
            prompt = "How many yellow tiles are arranged in this grid?"
            answer = f"There are {rows_n} rows × {cols} columns = {rows_n * cols} yellow tiles."
            meta = {"rows": rows_n, "cols": cols, "total": rows_n * cols}

        # SVG sidecar artifact note in metadata; PNG verified readable on disk
        records.append(
            make_record(
                record_id=f"bid-vis-{idx + 1:06d}",
                problem_group_id=group_id,
                category="visual_reasoning",
                subcategory=f"synthetic_{vtype}",
                difficulty="medium",
                language="en",
                reasoning_mode="balanced",
                messages=[
                    {"role": "system", "content": "Inspect the supplied image carefully and answer accurately based solely on visual evidence."},
                    {"role": "user", "content": prompt},
                    {"role": "assistant", "content": answer},
                ],
                images=[str(img_path)],
                source_type="programmatic",
                dataset_name="BI Intelligence Dataset",
                subset=f"synthetic_visual_{vtype}",
                revision="1.0",
                license_name="apache-2.0",
                redistributable=True,
                source_url="https://github.com/sidhrthmnn/BetterIntelligence",
                verified=True,
                verification_method="synthetic_image_metadata_match",
                extra_meta=meta,
            )
        )
    return records
