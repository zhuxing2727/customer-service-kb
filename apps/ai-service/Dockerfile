ARG PYTHON_IMAGE=python:3.12-slim
FROM ${PYTHON_IMAGE}
ARG PIP_INDEX_URL=https://pypi.org/simple
WORKDIR /app
ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1 PYTHONPATH=/app/src
COPY apps/ai-service/requirements.lock ./
RUN pip install --no-cache-dir --require-hashes -r requirements.lock
COPY apps/ai-service/src ./src
COPY infra/deployment /deployment
COPY infra/search /search
RUN useradd --system --uid 10001 --home /app app
USER app
EXPOSE 8001
CMD ["python", "-m", "uvicorn", "cskb_ai.api.app:app", "--host", "0.0.0.0", "--port", "8001"]
