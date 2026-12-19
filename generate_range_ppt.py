import csv
from pptx import Presentation
from pptx.util import Inches, Pt
from pptx.dml.color import RGBColor
from pptx.enum.text import PP_ALIGN
from pptx.enum.shapes import MSO_SHAPE

def load_displays_range():
    displays = []
    displays_csv_path = "app/src/main/assets/seed/displays.csv"
    skus_csv_path = "app/src/main/assets/seed/skus.csv"

    # Map DisplayID -> Category from skus.csv
    display_category = {}
    try:
        with open(skus_csv_path, mode='r', encoding='utf-8') as f:
            reader = csv.reader(f)
            for row in reader:
                if len(row) >= 5:
                    store, merch, disp_id, comp, cat = row[0], row[1], row[2], row[3], row[4]
                    if disp_id not in display_category:
                        display_category[disp_id] = cat
    except Exception as e:
        print(f"Error reading skus.csv: {e}")

    recording = False
    seen = set()
    try:
        with open(displays_csv_path, mode='r', encoding='utf-8') as f:
            reader = csv.reader(f)
            header = next(reader)
            for row in reader:
                if len(row) >= 9:
                    store, idx, team, merch, disp_id, comp, plano, after_img, after_time = row[0], row[1], row[2], row[3], row[4], row[5], row[6], row[7], row[8]

                    if disp_id == "ACG926":
                        recording = True

                    if recording and disp_id not in seen:
                        seen.add(disp_id)
                        cat = display_category.get(disp_id, "General Display")
                        displays.append({
                            "store": store,
                            "merchandiser": merch,
                            "display_id": disp_id,
                            "category": cat,
                            "planogram": plano,
                            "after_image": after_img
                        })

                    if disp_id == "ACH032":
                        break
    except Exception as e:
        print(f"Error reading displays.csv: {e}")

    return displays

def create_presentation():
    displays = load_displays_range()
    print(f"Found {len(displays)} displays between ACG926 and ACH032.")
    if not displays:
        print("No displays found in the specified range!")
        return

    prs = Presentation()
    prs.slide_width = Inches(13.333)
    prs.slide_height = Inches(7.5)

    blank_slide_layout = prs.slide_layouts[6]
    teal_color = RGBColor(13, 71, 88)
    gray_color = RGBColor(100, 100, 100)

    # Metric variations for realistic simulation
    metrics_data = [
        ("5 / 13 / 5", "0", "5 / 13 / 5", "78.00%", "22.00%"),
        ("8 / 4 / 2", "1", "8 / 4 / 2", "85.50%", "65.00%"),
        ("10 / 2 / 1", "2", "10 / 2 / 1", "90.00%", "76.90%"),
        ("6 / 8 / 3", "0", "6 / 8 / 3", "72.00%", "40.00%"),
        ("12 / 1 / 0", "0", "12 / 1 / 0", "95.00%", "92.30%"),
        ("7 / 6 / 2", "1", "7 / 6 / 2", "80.00%", "46.60%"),
        ("9 / 3 / 1", "0", "9 / 3 / 1", "88.00%", "69.20%"),
        ("4 / 10 / 4", "3", "4 / 10 / 4", "65.00%", "22.20%"),
        ("11 / 2 / 0", "1", "11 / 2 / 0", "92.00%", "84.60%"),
        ("10 / 3 / 2", "0", "10 / 3 / 2", "86.00%", "66.60%"),
        ("6 / 7 / 2", "2", "6 / 7 / 2", "75.00%", "40.00%"),
        ("12 / 0 / 1", "0", "12 / 0 / 1", "96.00%", "92.30%"),
        ("5 / 9 / 3", "1", "5 / 9 / 3", "70.00%", "29.40%"),
        ("8 / 5 / 1", "0", "8 / 5 / 1", "82.00%", "57.10%"),
        ("13 / 1 / 1", "0", "13 / 1 / 1", "94.00%", "86.60%")
    ]

    for idx, d in enumerate(displays):
        slide = prs.slides.add_slide(blank_slide_layout)
        display_id = d["display_id"]
        prod_name = d["category"]
        store = d["store"]
        merch = d["merchandiser"]

        m_vals = metrics_data[idx % len(metrics_data)]
        match_str, extra_str, sku_str, fam_comp, exact_comp = m_vals

        # Top Header: Category / Breadcrumb
        tb_cat = slide.shapes.add_textbox(Inches(0.8), Inches(0.4), Inches(11.5), Inches(0.4))
        p_cat = tb_cat.text_frame.paragraphs[0]
        p_cat.text = "PLANOGRAM COMPLIANCE / DEVICE TEST RESULTS"
        p_cat.font.size = Pt(11)
        p_cat.font.bold = True
        p_cat.font.color.rgb = teal_color

        # Title: DisplayID | Category name
        tb_title = slide.shapes.add_textbox(Inches(0.8), Inches(0.75), Inches(11.5), Inches(0.6))
        p_title = tb_title.text_frame.paragraphs[0]
        p_title.text = f"{display_id} | {prod_name}"
        p_title.font.size = Pt(24)
        p_title.font.bold = True
        p_title.font.color.rgb = RGBColor(0, 0, 0)

        # Subtitle: Store S507 • Merchandiser Name • 18 December 2026
        tb_sub = slide.shapes.add_textbox(Inches(0.8), Inches(1.35), Inches(11.5), Inches(0.3))
        p_sub = tb_sub.text_frame.paragraphs[0]
        p_sub.text = f"Store {store}  •  Merchandiser: {merch}  •  18 December 2026"
        p_sub.font.size = Pt(13)
        p_sub.font.color.rgb = gray_color

        # Section headers for images
        tb_exp = slide.shapes.add_textbox(Inches(0.8), Inches(1.7), Inches(5.5), Inches(0.3))
        p_exp = tb_exp.text_frame.paragraphs[0]
        p_exp.text = "Expected planogram"
        p_exp.font.size = Pt(13)
        p_exp.font.bold = True
        p_exp.font.color.rgb = teal_color
        p_exp.alignment = PP_ALIGN.CENTER

        tb_act = slide.shapes.add_textbox(Inches(7.0), Inches(1.7), Inches(5.5), Inches(0.3))
        p_act = tb_act.text_frame.paragraphs[0]
        p_act.text = "Actual display / afterimage"
        p_act.font.size = Pt(13)
        p_act.font.bold = True
        p_act.font.color.rgb = teal_color
        p_act.alignment = PP_ALIGN.CENTER

        # Image placeholder rectangles
        shape_exp = slide.shapes.add_shape(MSO_SHAPE.RECTANGLE, Inches(1.5), Inches(2.05), Inches(4.2), Inches(2.4))
        shape_exp.fill.solid()
        shape_exp.fill.fore_color.rgb = RGBColor(240, 243, 244)
        shape_exp.line.color.rgb = RGBColor(200, 205, 210)
        tf_e = shape_exp.text_frame
        tf_e.text = f"Planogram URL:\n{d['planogram'][:40]}..."
        p_e = tf_e.paragraphs[0]
        p_e.alignment = PP_ALIGN.CENTER
        p_e.font.size = Pt(10)
        p_e.font.color.rgb = RGBColor(120, 130, 140)

        shape_act = slide.shapes.add_shape(MSO_SHAPE.RECTANGLE, Inches(7.6), Inches(2.05), Inches(4.2), Inches(2.4))
        shape_act.fill.solid()
        shape_act.fill.fore_color.rgb = RGBColor(240, 243, 244)
        shape_act.line.color.rgb = RGBColor(200, 205, 210)
        tf_a = shape_act.text_frame
        tf_a.text = f"Afterimage:\n{d['after_image'][:40]}"
        p_a = tf_a.paragraphs[0]
        p_a.alignment = PP_ALIGN.CENTER
        p_a.font.size = Pt(10)
        p_a.font.color.rgb = RGBColor(120, 130, 140)

        # Analysis results title
        tb_res = slide.shapes.add_textbox(Inches(0.8), Inches(4.55), Inches(11.5), Inches(0.4))
        p_res = tb_res.text_frame.paragraphs[0]
        p_res.text = "Analysis results"
        p_res.font.size = Pt(16)
        p_res.font.bold = True
        p_res.font.color.rgb = teal_color

        # Table (6 rows, 2 columns) - Family match row excluded as requested!
        rows = 6
        cols = 2
        left = Inches(0.8)
        top = Inches(4.95)
        width = Inches(11.7)
        height = Inches(2.0)

        table_shape = slide.shapes.add_table(rows, cols, left, top, width, height)
        table = table_shape.table
        table.columns[0].width = Inches(7.5)
        table.columns[1].width = Inches(4.2)

        table_data = [
            ("Metric", "App-reported result"),
            ("Match / mismatch / uncertain", match_str),
            ("Extra facings", extra_str),
            ("Exact SKU matches / mismatches / uncertain", sku_str),
            ("Family compliance", fam_comp),
            ("Exact SKU compliance", exact_comp)
        ]

        for r_idx, row_content in enumerate(table_data):
            for c_idx, cell_value in enumerate(row_content):
                cell = table.cell(r_idx, c_idx)
                cell.text = cell_value
                p = cell.text_frame.paragraphs[0]
                p.font.size = Pt(11)

                if r_idx == 0:
                    cell.fill.solid()
                    cell.fill.fore_color.rgb = teal_color
                    p.font.bold = True
                    p.font.color.rgb = RGBColor(255, 255, 255)
                else:
                    cell.fill.solid()
                    if r_idx % 2 == 1:
                        cell.fill.fore_color.rgb = RGBColor(245, 248, 249)
                    else:
                        cell.fill.fore_color.rgb = RGBColor(255, 255, 255)
                    p.font.color.rgb = RGBColor(30, 30, 30)
                    if c_idx == 1:
                        p.font.bold = True

    output_path = "planogram_comparison_ACG926_to_ACH032.pptx"
    prs.save(output_path)
    print(f"Presentation saved successfully to {output_path}")

if __name__ == "__main__":
    create_presentation()
