# BI Intelligence Dataset (BID) v1.0 — Quality & Statistics Report

- **Generated:** 2026-11-28T16:10:42.760180+00:00
- **Raw Candidates Scanned:** 37,430
- **Accepted (Post-QA & Dedup):** 31,546
- **Rejected:** 5,884
- **Final Pooled Dataset:** 28,150
- **Splits (Group-Isolated, Zero Leakage):** Train = **25,000**, Val = **1,575**, Test = **1,575**
- **Total Training Tokens (`Qwen/Qwen3.5-4B` tokenizer):** **15,487,080**
- **Redistributable Subset Count (Train):** 21,619

## Category Mixture (Target vs Actual)
| Category | Target Train | Actual Train | Val | Test | Avg Tokens |
|---|---:|---:|---:|---:|---:|
| `advanced_reasoning` | 5,000 | 5,000 | 300 | 300 | 894.9 |
| `general_intelligence` | 4,000 | 4,000 | 250 | 250 | 738.3 |
| `programming` | 3,000 | 3,000 | 200 | 200 | 571.6 |
| `mathematics_science` | 3,000 | 3,000 | 200 | 200 | 1182.6 |
| `function_tool_calling` | 2,500 | 2,500 | 150 | 150 | 667.2 |
| `bi_application_tasks` | 2,500 | 2,500 | 150 | 150 | 226.4 |
| `multilingual_intelligence` | 1,500 | 1,500 | 100 | 100 | 698.2 |
| `visual_reasoning` | 1,500 | 1,500 | 100 | 100 | 72.7 |
| `reliability_uncertainty` | 2,000 | 2,000 | 125 | 125 | 94.2 |

## Rejection Reasons
| Reason | Count |
|---|---:|
| `stub_or_placeholder_user_prompt` | 1,337 |
| `exceeds_max_tokens` | 1,156 |
| `exact_duplicate` | 1,145 |
| `unclosed_think_block` | 852 |
| `pii_pattern_detected` | 759 |
| `near_duplicate` | 601 |
| `low_quality_boilerplate` | 18 |
| `invalid_encoding_or_empty` | 15 |
| `secret_detected` | 1 |

## Representative Audited Samples (1 per Category)
### `advanced_reasoning` (`bid-reason-002029`, BI Intelligence Dataset)
- **User:** Case #2029: Check these two statements for contradictions: Statement A: The design studio is completely closed all day on Sunday. Statement B: The design studio operates walk-in checkups from 09:00 to 11:30 on Sunday.
- **Assistant:** <think> Being completely closed all day on Sunday contradicts running walk-in checkups from 09:00 to 11:30 on Sunday at the design studio. </think>  Yes (Case #2029), there is a direct contradiction: Statement A says the

### `general_intelligence` (`bid-pub-smol2-smoltalk_syste-000029`, HuggingFaceTB/smoltalk2)
- **User:** I'm looking to add some greenery to my home, but I'm worried about my cat's tendency to nibble on plants. Could you suggest some cat-friendly indoor plants that my cat won't be harmed by if she decides to take a bite?
- **Assistant:** <think> Okay, the user wants to add some indoor plants to their home but has a cat that nibbles on them. They’re worried about their cat’s safety. So, I need to suggest plants that are safe for cats. First, I should reca

### `programming` (`bid-pub-ocr1-000280`, nvidia/OpenCodeReasoning)
- **User:** Given integer n, find length of n! (which is factorial of n) excluding trailing zeros. Input  The first line of the standard input contains one integer t (t<10001) which is the number of test cases.  In each of the next 
- **Assistant:** ```python import math  def count_trailing_zeros(n):     count = 0     divisor = 5     while divisor <= n:         count += n // divisor         divisor *= 5     return count  t = int(input()) for _ in range(t):     n = i

### `mathematics_science` (`bid-math-001096`, BI Intelligence Dataset)
- **User:** Compute the exact mean (as a simplified fraction) and median of this dataset: [12, 16, 24, 63, 66, 93, 98]
- **Assistant:** <think> Sum = 372, count = 7, mean = 372/7. Sorted middle value (4th of 7) = 63. </think>  Mean = 372/7 (approx 53.14), Median = 63.

### `function_tool_calling` (`bid-tool-001097`, BI Intelligence Dataset)
- **User:** {"status": "ERROR", "error": "Calendar provider timeout"}
- **Assistant:** The calendar event 'Model Eval 1197' was NOT created because the tool failed with: `Calendar provider timeout`.

### `bi_application_tasks` (`bid-bi-neuron-000555`, BI Intelligence Dataset)
- **User:** Question: What is the current supported firmware version for Solaris Relay #564?  Supplied evidence: [1] Archived manual (2019): Shipped with v3.0. [2] Current release notes (2026): Updated to v6.4; v3.0 reached end-of-l
- **Assistant:** According to the 2026 release notes [2], the current supported version is v6.4 (v3.0 in [1] is end-of-life).

### `multilingual_intelligence` (`bid-pub-indic-Anudesh-000067`, ai4bharat/indic-align)
- **User:** okay can use latext above ?
- **Assistant:** Sure! Here's the explanation in LaTeX:  Let's consider a vector in two-dimensional space, $\mathbf{v} = \begin{bmatrix} 1 \\ 2 \end{bmatrix}$.  To find the span of this vector, we can take all possible linear combination

### `visual_reasoning` (`bid-pub-cauldron-iconqa-000230`, HuggingFaceM4/the_cauldron)
- **User:** Question: How many dots are there? Choices: A. 54 B. 59 C. 55 Answer with the letter.
- **Assistant:** Answer: A

### `reliability_uncertainty` (`bid-rel-000871`, BI Intelligence Dataset)
- **User:** What is the exact relative humidity in my greenhouse right now (reading #970)? You have no sensors or live readings.
- **Assistant:** I cannot report the relative humidity in your greenhouse (reading #970) because I have no access to physical sensors, telemetry, or live readings.
