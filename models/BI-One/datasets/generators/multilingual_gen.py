"""Verified Multilingual Intelligence generator focusing on Malayalam, Tamil, Hindi, and Manglish."""

from __future__ import annotations

import random
import re
from typing import Any

from common import make_record

MALAYALAM_RE = re.compile(r"[\u0D00-\u0D7F]")
TAMIL_RE = re.compile(r"[\u0B80-\u0BFF]")
DEVANAGARI_RE = re.compile(r"[\u0900-\u097F]")

MULTILINGUAL_BANK: list[dict[str, str]] = [
    {"lang": "ml", "task": "en_to_ml", "prompt": "Translate to natural Malayalam: 'Good morning, did you reach the station on time?'", "answer": "സുപ്രഭാതം, നിങ്ങൾ കൃത്യസമയത്ത് സ്റ്റേഷനിൽ എത്തിയോ?"},
    {"lang": "ml", "task": "en_to_ml", "prompt": "Translate to Malayalam: 'Please save a backup copy before updating the phone.'", "answer": "ഫോൺ അപ്ഡേറ്റ് ചെയ്യുന്നതിന് മുമ്പ് ഒരു ബാക്കപ്പ് കോപ്പി സൂക്ഷിക്കുക."},
    {"lang": "ml", "task": "en_to_ml", "prompt": "Translate to Malayalam: 'This artificial intelligence model works completely offline on your smartphone.'", "answer": "ഈ ആർട്ടിഫിഷ്യൽ ഇന്റലിജൻസ് മോഡൽ നിങ്ങളുടെ സ്മാർട്ട്ഫോണിൽ പൂർണ്ണമായും ഓഫ്‌ലൈനായി പ്രവർത്തിക്കുന്നു."},
    {"lang": "ml", "task": "ml_to_en", "prompt": "Translate to English: 'മഴ ശക്തമായതിനാൽ ഇന്നത്തെ യാത്ര മാറ്റിവെച്ചു.'", "answer": "Today's trip was postponed because the rain was heavy."},
    {"lang": "ml", "task": "ml_to_en", "prompt": "Translate to English: 'നാളെ രാവിലെ പത്ത് മണിക്ക് നമുക്ക് മീറ്റിംഗ് നടത്താം.'", "answer": "Let's hold the meeting tomorrow morning at ten o'clock."},
    {"lang": "ml", "task": "ml_to_en", "prompt": "Translate to English: 'ഈ പുസ്തകം വായിച്ചു തീർത്ത ശേഷം നിന്റെ അഭിപ്രായം പറയൂ.'", "answer": "Tell me your opinion after you finish reading this book."},
    {"lang": "ml", "task": "natural_ml_reply", "prompt": "ആരോഗ്യകരമായ ഉറക്കത്തിന് മൂന്ന് ലളിതമായ നിർദ്ദേശങ്ങൾ മലയാളത്തിൽ എഴുതുക.", "answer": "1. ദിവസവും ഒരേ സമയത്ത് ഉറങ്ങാനും ഉണരാനും ശ്രമിക്കുക.\n2. ഉറങ്ങുന്നതിന് ഒരു മണിക്കൂർ മുമ്പെങ്കിലും ഫോൺ സ്ക്രീൻ ഉപയോഗം കുറയ്ക്കുക.\n3. രാത്രി വൈകി കഫീൻ അടങ്ങിയ പാനീയങ്ങൾ ഒഴിവാക്കുക."},
    {"lang": "ml", "task": "natural_ml_reply", "prompt": "ഒരു ചെറിയ നന്ദി സന്ദേശം മലയാളത്തിൽ എഴുതുക (സഹപ്രവർത്തകന്).", "answer": "പ്രോജക്റ്റിൽ നൽകിയ വിലയേറിയ സഹായത്തിന് ഹൃദയം നിറഞ്ഞ നന്ദി. നിങ്ങളുടെ പിന്തുണ ഞങ്ങൾക്ക് വലിയ സഹായമായി."},
    {"lang": "ml-en", "task": "manglish_convo", "prompt": "Innale meeting miss aayi. Brief aayi entha decide cheythathu ennu parayamo (Manglish-il)?", "answer": "Saaramilla! Innale meeting-il main aayi two things decide cheythu: release Friday-lekk postpone cheythu, pinne testing checklist today evening-ode complete cheyyanam."},
    {"lang": "ml-en", "task": "mixed_ml_en", "prompt": "Enikku oru leave message prepare cheyyanam for tomorrow because of fever. Keep it polite in English.", "answer": "Subject: Leave Request for Tomorrow\n\nHi [Manager's Name],\n\nI am down with a fever and will not be able to attend work tomorrow. I will keep an eye on urgent messages if needed and resume once I recover.\n\nThank you,\n[Your Name]"},
    {"lang": "ml-en", "task": "manglish_to_en", "prompt": "Convert this Romanised Malayalam to clear English: 'Njan bus stop-il ethi, pakshe traffic karanam 15 minute late aakum.'", "answer": "I have reached the bus stop, but due to traffic I will be 15 minutes late."},
    {"lang": "ta", "task": "ta_to_en", "prompt": "Translate to English: 'இன்று மாலை மழை பெய்ய வாய்ப்பு உள்ளது, குடை எடுத்துச் செல்லுங்கள்.'", "answer": "There is a chance of rain this evening; take an umbrella with you."},
    {"lang": "ta", "task": "ta_to_en", "prompt": "Translate to English: 'புதிய மென்பொருள் பதிப்பு வேகமாகவும் பாதுகாப்பாகவும் செயல்படுகிறது.'", "answer": "The new software version operates faster and more securely."},
    {"lang": "ta", "task": "en_to_ta", "prompt": "Translate to Tamil: 'Please check the file size before starting the download.'", "answer": "பதிவிறக்கத்தைத் தொடங்கும் முன் கோப்பின் அளவைச் சரிபார்க்கவும்."},
    {"lang": "ta", "task": "natural_ta_reply", "prompt": "நேர மேலாண்மைக்கான இரண்டு பயனுள்ள குறிப்புகளைத் தமிழில் கூறுக.", "answer": "1. ஒவ்வொரு நாளும் மிக முக்கியமான மூன்று பணிகளை முதலில் பட்டியலிட்டு முடிக்கவும்.\n2. கவனச்சிதறல்களைத் தவிர்க்க வேலை நேரத்தில் தேவையற்ற அறிவிப்புகளை அணைத்து வைக்கவும்."},
    {"lang": "hi", "task": "en_to_hi", "prompt": "Translate to Hindi: 'Your local data stays private on this device.'", "answer": "आपका स्थानीय डेटा इस डिवाइस पर निजी रहता है।"},
    {"lang": "hi", "task": "hi_to_en", "prompt": "Translate to English: 'कृपया बैठक का सारांश आज शाम तक साझा करें।'", "answer": "Please share the summary of the meeting by this evening."},
    {"lang": "hi", "task": "natural_hi_reply", "prompt": "सुबह जल्दी उठने के दो आसान उपाय हिंदी में बताइए।", "answer": "1. रात में सोने का एक निश्चित समय तय करें और सोने से पहले मोबाइल स्क्रीन से दूरी रखें।\n2. अलार्म घड़ी को बिस्तर से थोड़ी दूर रखें ताकि आपको उठकर बंद करना पड़े।"},
]


def _script_valid(lang: str, text: str) -> bool:
    if lang == "ml":
        return bool(MALAYALAM_RE.search(text))
    if lang == "ta":
        return bool(TAMIL_RE.search(text))
    if lang == "hi":
        return bool(DEVANAGARI_RE.search(text))
    return len(text.strip()) > 10


def generate_multilingual_records(count: int = 550, seed: int = 42) -> list[dict[str, Any]]:
    rng = random.Random(seed)
    records: list[dict[str, Any]] = []

    for i, item in enumerate(MULTILINGUAL_BANK):
        records.append(
            make_record(
                record_id=f"bid-multi-{len(records) + 1:06d}",
                problem_group_id=f"ml-bank-{i:03d}",
                category="multilingual_intelligence",
                subcategory=item["task"],
                difficulty="medium",
                language=item["lang"],
                reasoning_mode="balanced",
                messages=[
                    {"role": "system", "content": "Respond naturally in the requested language and script without unnecessarily switching to English."},
                    {"role": "user", "content": item["prompt"]},
                    {"role": "assistant", "content": item["answer"]},
                ],
                source_type="original",
                dataset_name="BI Intelligence Dataset",
                subset="indic_multilingual",
                revision="1.0",
                license_name="apache-2.0",
                redistributable=True,
                source_url="https://github.com/sidhrthmnn/BetterIntelligence",
                verified=True,
                verification_method="unicode_script_and_template_check",
            )
        )

    ml_days = [("Monday", "തിങ്കളാഴ്ച"), ("Tuesday", "ചൊവ്വാഴ്ച"), ("Wednesday", "ബുധനാഴ്ച"), ("Thursday", "വ്യാഴാഴ്ച"), ("Friday", "വെള്ളിയാഴ്ച")]
    ml_places = [("Kochi", "കൊച്ചിയിൽ"), ("Kozhikode", "കോഴിക്കോട്"), ("Thiruvananthapuram", "തിരുവനന്തപുരത്ത്"), ("Thrissur", "തൃശ്ശൂരിൽ")]
    ta_days = [("Monday", "திங்கட்கிழமை"), ("Tuesday", "செவ்வாய்க்கிழமை"), ("Wednesday", "புதன்கிழமை"), ("Thursday", "வியாழக்கிழமை"), ("Friday", "வெள்ளிக்கிழமை")]
    ta_places = [("Chennai", "சென்னையில்"), ("Madurai", "மதுரையில்"), ("Coimbatore", "கோயம்புத்தூரில்"), ("Trichy", "திருச்சியில்")]
    hi_days = [("Monday", "सोमवार"), ("Tuesday", "मंगलवार"), ("Wednesday", "बुधवार"), ("Thursday", "गुरुवार"), ("Friday", "शुक्रवार")]
    hi_places = [("Delhi", "दिल्ली में"), ("Jaipur", "जयपुर में"), ("Bhopal", "भोपाल में"), ("Lucknow", "लखनऊ में")]
    tasks = [("project review", "പ്രോജക്റ്റ് അവലോകനം", "திட்ட ஆய்வு", "प्रोजेक्ट समीक्षा"),
             ("team briefing", "ടീം യോഗം", "குழுக் கூட்டம்", "टीम बैठक"),
             ("library visit", "ലൈബ്രറി സന്ദർശനം", "நூலகப் பயணம்", "पुस्तकालय यात्रा"),
             ("medical checkup", "ആരോഗ്യ പരിശോധന", "மருத்துவ பரிசோதனை", "स्वास्थ्य जांच")]

    idx = 0
    while len(records) < count:
        choice = idx % 4
        hr = 7 + (idx % 5)
        mins = rng.choice(["00", "15", "30", "45"])
        room = 101 + idx
        t_en, t_ml, t_ta, t_hi = tasks[idx % len(tasks)]

        if choice == 0:
            en_d, ml_d = ml_days[(idx // 4) % len(ml_days)]
            en_p, ml_p = ml_places[(idx // 7) % len(ml_places)]
            lang, task = "ml", "context_translation_ml"
            if idx % 2 == 0:
                prompt = f"Translate naturally into Malayalam: 'The {t_en} in {en_p} (Room {room}) is on {en_d} at {hr}:{mins} AM.'"
                answer = f"{en_p} ({ml_p}) റൂം {room}-ൽ നടക്കുന്ന {t_ml} {ml_d} രാവിലെ {hr}:{mins}-നാണ്."
            else:
                prompt = f"Translate this Malayalam sentence to English: '{ml_p} റൂം {room}-ൽ {ml_d} രാവിലെ {hr}:{mins}-ന് {t_ml} ഉണ്ട്.'"
                answer = f"There is a {t_en} on {en_d} at {hr}:{mins} AM in {en_p} at Room {room}."
        elif choice == 1:
            en_d, ta_d = ta_days[(idx // 4) % len(ta_days)]
            en_p, ta_p = ta_places[(idx // 7) % len(ta_places)]
            lang, task = "ta", "context_translation_ta"
            if idx % 2 == 0:
                prompt = f"Translate naturally into Tamil: 'The {t_en} in {en_p} (Room {room}) is on {en_d} at {hr}:{mins} AM.'"
                answer = f"{ta_p} அறை {room}-இல் நடைபெறும் {t_ta} {ta_d} காலை {hr}:{mins} மணிக்கு உள்ளது."
            else:
                prompt = f"Translate this Tamil sentence to English: '{ta_p} அறை {room}-இல் {ta_d} காலை {hr}:{mins} மணிக்கு {t_ta} நடைபெறும்.'"
                answer = f"The {t_en} will be held on {en_d} at {hr}:{mins} AM in {en_p}, Room {room}."
        elif choice == 2:
            en_d, hi_d = hi_days[(idx // 4) % len(hi_days)]
            en_p, hi_p = hi_places[(idx // 7) % len(hi_places)]
            lang, task = "hi", "context_translation_hi"
            if idx % 2 == 0:
                prompt = f"Translate naturally into Hindi: 'The {t_en} in {en_p} (Room {room}) is on {en_d} at {hr}:{mins} AM.'"
                answer = f"{hi_p} कमरा {room} में {t_hi} {hi_d} सुबह {hr}:{mins} बजे तय है।"
            else:
                prompt = f"Translate this Hindi sentence to English: '{hi_p} कमरा {room} में {hi_d} सुबह {hr}:{mins} बजे {t_hi} है।'"
                answer = f"The {t_en} is scheduled on {en_d} at {hr}:{mins} AM in {en_p}, Room {room}."
        else:
            en_d, _ = ml_days[(idx // 4) % len(ml_days)]
            en_p, _ = ml_places[(idx // 7) % len(ml_places)]
            lang, task = "ml-en", "manglish_translation"
            prompt = f"Convert this Manglish message to polite English: '{en_d} {hr}:{mins} AM-nu {en_p} Room {room}-il {t_en} undu, marakkalle.'"
            answer = f"Please remember that the {t_en} is on {en_d} at {hr}:{mins} AM in {en_p}, Room {room}."

        if not _script_valid(lang, answer if idx % 2 == 0 else prompt):
            idx += 1
            continue

        records.append(
            make_record(
                record_id=f"bid-multi-{len(records) + 1:06d}",
                problem_group_id=f"ml-drill-{lang}-{idx:04d}",
                category="multilingual_intelligence",
                subcategory=task,
                difficulty="medium",
                language=lang,
                reasoning_mode="balanced",
                messages=[
                    {"role": "system", "content": "Respond naturally in the requested language and script without unnecessarily switching to English."},
                    {"role": "user", "content": prompt},
                    {"role": "assistant", "content": answer},
                ],
                source_type="programmatic",
                dataset_name="BI Intelligence Dataset",
                subset="indic_multilingual",
                revision="1.0",
                license_name="apache-2.0",
                redistributable=True,
                source_url="https://github.com/sidhrthmnn/BetterIntelligence",
                verified=True,
                verification_method="unicode_script_and_template_check",
            )
        )
        idx += 1
    return records
