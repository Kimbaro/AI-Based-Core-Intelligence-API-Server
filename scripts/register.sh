#!/usr/bin/env bash
# 회원가입 HTTP 요청 (curl). 기본: localhost:9000, loginId=testuser, password=test1234
# 사용: ./scripts/register.sh
#      ./scripts/register.sh myid mypass
#      BASE_URL=http://api.example.com ./scripts/register.sh myid mypass

BASE_URL="${BASE_URL:-http://localhost:9000/api/v1}"
LOGIN_ID="${1:-testuser}"
PASSWORD="${2:-test1234}"
DISPLAY_NAME="${3:-}"

BODY=$(cat <<EOF
{"loginId":"$LOGIN_ID","password":"$PASSWORD","displayName":"$DISPLAY_NAME"}
EOF
)

echo "POST $BASE_URL/auth/register"
echo "body: loginId=$LOGIN_ID, password=****, displayName=$DISPLAY_NAME"
echo ""

RES=$(curl -s -w "\n%{http_code}" -X POST "$BASE_URL/auth/register" \
  -H "Content-Type: application/json" \
  -d "$BODY")

HTTP_CODE=$(echo "$RES" | tail -n1)
BODY_ONLY=$(echo "$RES" | sed '$d')

echo "HTTP $HTTP_CODE"
echo "$BODY_ONLY" | jq . 2>/dev/null || echo "$BODY_ONLY"
