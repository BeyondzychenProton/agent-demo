FROM python:3.12.11-slim-bookworm
ENV PYTHONDONTWRITEBYTECODE=1 MPLBACKEND=Agg MPLCONFIGDIR=/tmp/matplotlib HOME=/tmp
RUN apt-get update && apt-get install -y --no-install-recommends \
    coreutils grep findutils sed tar fonts-noto-cjk fontconfig \
    && rm -rf /var/lib/apt/lists/* \
    && python3 -m pip install --no-cache-dir \
    pandas==2.3.2 openpyxl==3.1.5 XlsxWriter==3.2.5 matplotlib==3.10.6 \
    python-docx==1.2.0 pdfplumber==0.11.7 pypdf==6.0.0 \
    && useradd --uid 10001 --no-create-home office \
    && mkdir -p /workspace/files /workspace/work /workspace/outputs \
    && chown office:office /workspace/work /workspace/outputs
# Matplotlib 只枚举 TTC 的首个字体。单独安装简体中文字体，让普通绘图脚本也能显示中文。
RUN python3 - <<'PY'
from fontTools.ttLib import TTCollection
fonts = TTCollection("/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc", lazy=True)
sc = next(font for font in fonts if font["name"].getDebugName(1) == "Noto Sans CJK SC")
sc.save("/usr/local/share/fonts/NotoSansCJK-SC.otf")
PY
ENV MATPLOTLIBRC=/etc/office/matplotlibrc
RUN fc-cache -f && mkdir -p /etc/office && echo 'font.sans-serif: Noto Sans CJK SC, DejaVu Sans' > "$MATPLOTLIBRC"
COPY smoke.py /opt/office/smoke.py
WORKDIR /workspace
USER 10001:10001
RUN for cmd in sh stat grep find sed tar base64 python3; do command -v "$cmd" || exit 1; done \
    && stat --version | grep 'GNU coreutils' && fc-list :lang=zh | grep -q Noto
CMD ["sleep", "infinity"]
