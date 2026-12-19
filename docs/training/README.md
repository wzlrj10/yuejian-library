# 「阅见」实训报告维护说明

[校园图书馆实训报告.md](校园图书馆实训报告.md) 是正文主稿。移动或打包主稿时，请一并保留 `figures/`（数据流、流程和代码图）与 `screenshots/`（桌面界面原色截图）。

- 章节使用 Markdown 标题；表格使用管道表格，表题写在空行后的 `: 表 …`。
- 图独占一段，方括号内写完整的图号和图题，不再另起段重复。`{width=14.5cm}` 用于限定导出宽度，适配参考样式的 A4 正文栏。普通 Markdown 预览可能不显示图题，或直接显示宽度属性；Pandoc 会把它们解析为图题和图片尺寸。
- 数据流图、流程图和代码图使用白底、深色文字的 PNG。代码图取自项目中的 Java、Vue、SQL 和 PowerShell 源文件，保留文件名与实际行号。源码变化后，可在项目根目录用装有 Pillow 的 Python 运行 `python scripts/report/render_training_figures.py` 重绘。
- 界面截图用原色 JPG，放在解释该操作的正文之后。桌面截图较宽，采用一图一行的 14.5 cm 正文宽度，不把两个完整页面并排缩小；页面较长时按操作或滚动位置拆成多图。文件名使用小写英文和连字符，图题写清截图所展示的状态，并保持章内编号连续。
- 截图有公开或展示限制时，先检查画面没有密码、令牌及不宜公开的人员信息。实测界面、流程图和代码图各自承担不同的说明任务；比如模式标签不能替代后端的实际调用日志。

```markdown
![图 2-1 系统上下文数据流图](figures/system-context.png){width=14.5cm}

![图 4-1 阅见首页首屏与服务入口](screenshots/home.jpg){width=14.5cm}
```

可以先输出临时 HTML，检查图题、图片路径和内嵌资源；正式分页、图题样式和个别截图的可读性留到 Word 定稿时确认。该预检不会生成 Word：

```powershell
pandoc --from=markdown --standalone --embed-resources --fail-if-warnings `
  --resource-path="docs/training" `
  "docs/training/校园图书馆实训报告.md" `
  --output="$env:TEMP/阅见实训报告预览.html"
```

## 定稿后导出 Word

安装 Pandoc 后，从项目根目录执行：

```powershell
pandoc --from=markdown --standalone --toc --toc-depth=2 `
  --resource-path="docs/training" `
  "docs/training/校园图书馆实训报告.md" `
  --output="docs/training/阅见实训报告.docx"
```

如需沿用参考样式，定稿时可另备 `reference.docx`，在命令中加入 `--reference-doc="路径"`。它可以提供字体、样式、页面尺寸和边距等设置；单独封面、目录位置、分节起始页码和最终分页仍需按提交格式检查。本阶段只维护 Markdown 与图片。
