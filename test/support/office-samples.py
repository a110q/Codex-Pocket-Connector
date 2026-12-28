"""Optional Android fixture for file-view-ui-server.mjs. Uses openpyxl and python-pptx."""
from pathlib import Path
from sys import argv
from zipfile import ZipFile, ZIP_DEFLATED
from datetime import date
from openpyxl import Workbook
from pptx import Presentation

directory = Path(argv[1]).resolve()
assert directory.is_dir() and directory.is_relative_to(Path.cwd().resolve() / ".private/tests")


def paragraph(text):
    return f'<w:p><w:r><w:t>{text}</w:t></w:r></w:p>'


word = [
    paragraph('春季阅读计划'),
    paragraph('本月从短篇开始，每周选一个主题。读完以后，记下最想和大家分享的一句话。'),
    paragraph('第一周　认识身边的植物'),
    paragraph('观察窗台上的叶子，画出轮廓，再把发现写成一段话。'),
    '<w:tbl><w:tblGrid><w:gridCol w:w="4100"/><w:gridCol w:w="4100"/></w:tblGrid>',
]
for row in [('阅读材料', '小组任务'), ('植物图鉴', '做一张观察卡'), ('自然笔记', '分享一段摘录')]:
    word.append('<w:tr>' + ''.join('<w:tc>' + paragraph(cell) + '</w:tc>' for cell in row) + '</w:tr>')
word.extend(['</w:tbl>', paragraph('第二周　走进图书馆'), paragraph('带上观察卡，交换阅读笔记，选出下一周的共读书目。')])
with ZipFile(directory / '共读计划 (春季).docx', 'x', ZIP_DEFLATED) as doc:
    doc.writestr('[Content_Types].xml', '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">'
                 '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>'
                 '<Default Extension="xml" ContentType="application/xml"/>'
                 '<Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>')
    doc.writestr('_rels/.rels', '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">'
                 '<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>')
    doc.writestr('word/document.xml', '<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>' +
                 ''.join(word) + '<w:sectPr/></w:body></w:document>')

book = Workbook()
sheet = book.active
sheet.title = '阅读进度'
sheet.append(['共读小组', '已读册数', '完成率', '分享日', '主题'])
for i, (group, count, theme) in enumerate([
    ('向日葵组', 18, '植物观察'), ('海棠组', 16, '自然笔记'), ('木棉组', 14, '城市地图'),
    ('水杉组', 20, '山川河流'), ('樱花组', 12, '候鸟迁徙'), ('银杏组', 15, '林间故事'),
    ('丁香组', 17, '昆虫世界'), ('芙蓉组', 11, '星空探索'), ('茉莉组', 19, '天文日历')
], start=2):
    sheet.append([group, count, count / 20, date(2027, 3, i + 2), theme])
    sheet[f'C{i}'].number_format = '0%'
    sheet[f'D{i}'].number_format = 'mm-dd-yy'
summary = book.create_sheet('借阅统计')
summary.append(['类别', '借出', '归还'])
summary.append(['自然科学', 62, 39])
summary.append(['文学艺术', 47, 36])
summary['A38'] = '月底复核'
summary['C38'] = '已核实'
book.create_sheet('未发布草稿').sheet_state = 'hidden'
book.save(directory / '阅读记录 #1.xlsx')

presentation = Presentation()
for title, lines in [
    ('春天的第一本书', ['读书会 · 春季分享', '从一片叶子开始，记录身边的自然。', '本期主题', '观察植物，认识季节的变化。']),
    ('一起做观察卡', ['01　画下叶子轮廓', '02　记录叶脉与颜色', '03　写下今天的发现', '下次见面，带上自己的观察卡。'])
]:
    slide = presentation.slides.add_slide(presentation.slide_layouts[1])
    slide.shapes.title.text = title
    slide.placeholders[1].text = '\n'.join(lines)
presentation.save(directory / '春季分享.pptx')
