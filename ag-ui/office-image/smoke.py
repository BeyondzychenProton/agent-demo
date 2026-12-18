"""合成样本自检，仅在隔离试用容器中运行。"""
import os
from pathlib import Path
import subprocess
import warnings

import docx
import matplotlib.pyplot as plt
import openpyxl
import pandas as pd
import pdfplumber
import pypdf
import xlsxwriter


def check():
    assert os.getuid() == 10001
    assert Path.cwd() == Path("/workspace")
    assert not os.access("files", os.W_OK)
    assert not os.access("/workspace", os.W_OK)
    assert Path("/sys/fs/cgroup/memory.max").read_text().strip() == str(2 * 1024**3)
    quota, period = Path("/sys/fs/cgroup/cpu.max").read_text().split()
    assert quota == period
    assert int(Path("/sys/fs/cgroup/pids.max").read_text()) <= 128
    assert {p.name for p in Path("/sys/class/net").iterdir()} == {"lo"}
    for cwd in (None, "work"):
        subprocess.run(["sh", "-c", "pwd && stat ."], cwd=cwd, check=True, timeout=60)
    data = pd.DataFrame({"金额": [300, 60]})
    data.to_excel("work/sample.xlsx", engine="xlsxwriter", index=False)
    assert openpyxl.load_workbook("work/sample.xlsx").active["A2"].value == 300
    # 验证默认配置，不能在自检里指定字体掩盖普通脚本的缺字问题。
    with warnings.catch_warnings():
        warnings.filterwarnings("error", message=r"Glyph .* missing from font")
        plt.bar(["销售部", "研发部"], data["金额"])
        plt.savefig("outputs/check.png")
    assert Path("outputs/check.png").stat().st_size > 0
    print("office smoke passed")


if __name__ == "__main__":
    check()
