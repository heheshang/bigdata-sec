FROM python:3.11-slim
WORKDIR /app
RUN addgroup --system appgroup && adduser --system --ingroup appgroup appuser
COPY requirements.txt setup.py pyproject.toml ./
RUN pip install --no-cache-dir -r requirements.txt
COPY bigdata_sec/ bigdata_sec/
RUN pip install --no-cache-dir -e ".[langgraph]"
USER appuser
HEALTHCHECK --interval=30s --timeout=5s --retries=3 \
  CMD python -c "import bigdata_sec; print('ok')" || exit 1
CMD ["python", "-m", "pytest", "tests/", "-v"]
