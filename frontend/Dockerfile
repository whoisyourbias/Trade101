# 저장소 루트에서 빌드한다: docker build -f frontend/Dockerfile .
FROM --platform=$BUILDPLATFORM node:24-alpine AS build
WORKDIR /src/frontend
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci
COPY frontend/ ./
COPY scripts/tutor-intro/media/ /src/scripts/tutor-intro/media/
RUN npm run build

FROM nginx:1.30-alpine
# 템플릿에서 $host 같은 Nginx 변수는 남기고 TRADE101_ 변수만 바꾼다.
ENV NGINX_ENVSUBST_FILTER=^TRADE101_
COPY frontend/nginx/default.conf.template /etc/nginx/templates/default.conf.template
COPY --from=build /src/frontend/dist /usr/share/nginx/html
