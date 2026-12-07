# LangGraph 워커와 FastAPI 접수 서버가 같은 이미지를 쓴다 (실행 명령만 다름, compose.yaml 참고)
FROM python:3.12-slim
WORKDIR /app
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY review_agent ./review_agent
ENV PYTHONUNBUFFERED=1
EXPOSE 8000
CMD ["uvicorn", "review_agent.api:app", "--host", "0.0.0.0", "--port", "8000"]
