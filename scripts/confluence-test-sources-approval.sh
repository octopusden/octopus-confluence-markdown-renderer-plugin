#!/usr/bin/env bash
# End-to-end check of the Sources screen roles against the local test Confluence (docker-compose.yml) with the plugin installed:
# a space administrator sees the sources and can add one, which stays inactive until a Confluence administrator approves it;
# only a Confluence administrator edits, deletes, approves and sees the Plain URL switch.
# Needs the admin credentials like confluence-timebomb-license.sh (env or confluence-test.env), the passwords of the users it creates
# (E2E_SPACE_ADMIN_PASSWORD, E2E_USER_PASSWORD, E2E_CONFLUENCE_ADMIN_PASSWORD, same place) and a space (default MDR).
# It creates the users e2e-spaceadmin / e2e-user / e2e-confadmin and a source "e2e-source" (removed at the end). e2e-confadmin is a
# Confluence administrator through the group e2e-admins (not confluence-administrators, which passes every space check by itself) and has
# no right in the space; it is taken out of the group at the end, also when the run stops half way. Passwords never go on a command line, where `ps` would show them.
set -uo pipefail

BASE_URL="${CONFLUENCE_URL:-http://localhost:8090}"
SPACE="${SPACE_KEY:-MDR}"
ENV_FILE="$(dirname "$0")/../confluence-test.env"
if [[ -f "$ENV_FILE" ]]; then set -a; . "$ENV_FILE"; set +a; fi
: "${CONFLUENCE_ADMIN_USER:?set CONFLUENCE_ADMIN_USER (or create confluence-test.env)}"
: "${CONFLUENCE_ADMIN_PASSWORD:?set CONFLUENCE_ADMIN_PASSWORD (or create confluence-test.env)}"
: "${E2E_SPACE_ADMIN_PASSWORD:?set E2E_SPACE_ADMIN_PASSWORD in confluence-test.env}"
: "${E2E_USER_PASSWORD:?set E2E_USER_PASSWORD in confluence-test.env}"
: "${E2E_CONFLUENCE_ADMIN_PASSWORD:?set E2E_CONFLUENCE_ADMIN_PASSWORD in confluence-test.env}"

WORK="$(mktemp -d)"
# what the run changed on the instance is undone also when it stops half way; above all no administrator with a known password stays behind
CONFADMIN_IN_GROUP=; SOURCE_ADDED=; PAGE_ID=; PLAIN_URL_WAS=
cleanup() {
  local status=$? z="$WORK/z.html"
  if [[ -n "$SOURCE_ADDED" || -n "$PLAIN_URL_WAS" ]]; then
    page "$ADMIN" "$z" > /dev/null
    [[ -n "$SOURCE_ADDED" ]] && post "$ADMIN" "$(token "$z")" "$z" rqAction=delete pickedKey=e2e-source
    [[ -n "$PLAIN_URL_WAS" ]] && post "$ADMIN" "$(token "$z")" "$z" rqAction=savePlainUrlChoice "isChecked=$PLAIN_URL_WAS"
  fi
  [[ -n "$PAGE_ID" ]] && curl -sS -b "$ADMIN" -H 'X-Atlassian-Token: no-check' -X DELETE -o /dev/null "$BASE_URL/rest/api/content/$PAGE_ID"
  if [[ -n "$CONFADMIN_IN_GROUP" ]] && ! rpc removeUserFromGroup '["e2e-confadmin","e2e-admins"]' 2> /dev/null | grep -q true; then
    echo "WARNING: e2e-confadmin is still a Confluence administrator: take it out of the group e2e-admins by hand" >&2; status=1
  fi
  rm -rf "$WORK"; exit $status
}
trap cleanup EXIT; trap 'exit 130' INT TERM HUP
SCREEN="$BASE_URL/plugins/markdown-renderer-plugin/manageSources.action?key=$SPACE"
# the test source: abstract data only (example.com is reserved for documentation)
SRC_URL="https://git.example.com"; EVIL_URL="https://other.example.com"; OTHER_URL="https://elsewhere.example.com"
fails=0
ok()   { echo "PASS  $1"; }
fail() { echo "FAIL  $1"; fails=$((fails + 1)); }
has()  { grep -q -- "$2" "$1"; }
refused() { grep -Eq "id=\"errMsg\"[^>]*>$2" "$1"; } # the server's error box (the lead text and the page script carry the same words)
row_status() { python3 -c 'import re,sys; m = re.search(re.escape(sys.argv[2]) + r".*?(Inactive|Active|Pending approval)", open(sys.argv[1]).read(), re.S); sys.exit(0 if m and m.group(1) == sys.argv[3] else 1)' "$1" "$2" "$3"; }
check() { if "${@:2}"; then ok "$1"; else fail "$1"; fi; }  # check "<what>" cmd args...

login() { # login <jar> <user> <password>
  curl -sS -c "$1" -b "$1" -o /dev/null "$BASE_URL/login.action"
  printf '%s' "$3" | curl -sS -c "$1" -b "$1" -o /dev/null --data-urlencode "os_username=$2" --data-urlencode "os_password@-" --data-urlencode "login=Log in" "$BASE_URL/dologin.action"
}
page() { curl -sS -L -c "$1" -b "$1" -o "$2" -w '%{http_code}' "$SCREEN"; } # page <jar> <out>
token() { sed -n 's/.*name="atl_token" value="\([^"]*\)".*/\1/p' "$1" | head -1; }
post() { # post <jar> <token> <out> name=value...   (the form fields of the screen)
  local jar="$1" tok="$2" out="$3"; shift 3
  local args=(); for kv in "$@"; do args+=(--data-urlencode "$kv"); done
  curl -sS -L -c "$jar" -b "$jar" -o "$out" --data-urlencode "atl_token=$tok" "${args[@]}" "$SCREEN"
}
sources_list() { curl -sS -b "$1" -H "Accept: application/json" "$BASE_URL/rest/mdrenderer_rest/1.0/mdrenderer/sourcesList"; }
export -f sources_list; export BASE_URL # for the bash -c checks below

# --- setup: users, space permission, websudo for the admin's remote API calls
ADMIN="$WORK/admin.jar"; SA="$WORK/sa.jar"; USER_J="$WORK/user.jar"; CA="$WORK/ca.jar"
login "$ADMIN" "$CONFLUENCE_ADMIN_USER" "$CONFLUENCE_ADMIN_PASSWORD"
curl -sS -L -c "$ADMIN" -b "$ADMIN" -o "$WORK/p.html" "$BASE_URL/admin/users/browseusers.action"
printf '%s' "$CONFLUENCE_ADMIN_PASSWORD" | curl -sS -c "$ADMIN" -b "$ADMIN" -o /dev/null --data-urlencode "atl_token=$(token "$WORK/p.html")" --data-urlencode "password@-" \
  --data-urlencode "authenticate=Confirm" --data-urlencode "destination=/admin/users/browseusers.action" "$BASE_URL/doauthenticate.action"
# rpc <method> <json params>: the json goes through stdin (it may carry a password)
rpc() { printf '%s' "$2" | curl -sS -c "$ADMIN" -b "$ADMIN" -X POST -H 'Content-Type: application/json' -d @- "$BASE_URL/rpc/json-rpc/confluenceservice-v2/$1"; }
add_user() { # add_user <name> <full name> <password>; a repeat is refused, fine
  rpc addUser "$(N="$1" F="$2" P="$3" python3 -c 'import json,os; print(json.dumps([{"name": os.environ["N"], "fullname": os.environ["F"], "email": os.environ["N"] + "@example.com"}, os.environ["P"]]))')" > /dev/null
}
add_user e2e-spaceadmin "E2E Space Admin" "$E2E_SPACE_ADMIN_PASSWORD"
add_user e2e-user "E2E User" "$E2E_USER_PASSWORD"
add_user e2e-confadmin "E2E Confluence Admin" "$E2E_CONFLUENCE_ADMIN_PASSWORD"
# the group e2e-admins holds the global permission "Confluence Administrator". The remote API does not grant it, so the permissions form does:
# it is sent back with every value it shows, plus the two of the group
rpc addGroup '["e2e-admins"]' > /dev/null
curl -sS -L -c "$ADMIN" -b "$ADMIN" -o "$WORK/perm.html" "$BASE_URL/admin/permissions/editglobalpermissions.action"
python3 - "$WORK/perm.html" > "$WORK/perm.txt" <<'PY'
import re, sys, urllib.parse
form = open(sys.argv[1]).read()
form = form[form.find('id="editglobalperms"'):]
form = form[:form.find('</form>')]
fields = []
for tag in re.findall(r'<input[^>]*>', form):
    kind, name, value = (re.search(r'%s="([^"]*)"' % a, tag) for a in ('type', 'name', 'value'))
    if name and kind and (kind.group(1) == 'hidden' or (kind.group(1) == 'checkbox' and 'checked' in tag)):
        fields.append((name.group(1), value.group(1) if value else 'on'))
fields += [('confluence_checkbox_useconfluence_group_e2e-admins', 'on'), ('confluence_checkbox_administrateconfluence_group_e2e-admins', 'on'),
           ('confirm', 'Save all')]
print(urllib.parse.urlencode(fields))
PY
curl -sS -c "$ADMIN" -b "$ADMIN" -o /dev/null -H 'Content-Type: application/x-www-form-urlencoded' --data-binary @"$WORK/perm.txt" \
  "$BASE_URL/admin/permissions/doeditglobalpermissions.action"
CONFADMIN_IN_GROUP=1; rpc addUserToGroup '["e2e-confadmin","e2e-admins"]' > /dev/null
rpc addPermissionToSpace "[\"VIEWSPACE\",\"e2e-spaceadmin\",\"$SPACE\"]" > /dev/null
rpc addPermissionToSpace "[\"SETSPACEPERMISSIONS\",\"e2e-spaceadmin\",\"$SPACE\"]" > /dev/null
login "$SA" e2e-spaceadmin "$E2E_SPACE_ADMIN_PASSWORD"
login "$USER_J" e2e-user "$E2E_USER_PASSWORD"
login "$CA" e2e-confadmin "$E2E_CONFLUENCE_ADMIN_PASSWORD"

# a clean start, in case an earlier run stopped half way
page "$ADMIN" "$WORK/a.html" > /dev/null
post "$ADMIN" "$(token "$WORK/a.html")" "$WORK/x.html" rqAction=delete pickedKey=e2e-source

# --- the screen for each role
code="$(page "$ADMIN" "$WORK/a.html")"
check "Confluence admin: screen opens (HTTP $code)" has "$WORK/a.html" "Add source"
check "Confluence admin: sees the Plain URL switch" has "$WORK/a.html" 'id="allowPlainUrl"'

# a Confluence administrator approves on the screen of any space, also one where they have no right at all
code="$(page "$CA" "$WORK/c.html")"
check "Confluence admin without rights in the space: screen opens with the admin buttons (HTTP $code)" bash -c "grep -q 'Add source' '$WORK/c.html' && grep -q 'id=\"allowPlainUrl\"' '$WORK/c.html'"
curl -sS -L -b "$CA" -o "$WORK/c-home.html" "$BASE_URL/display/$SPACE"
check "Confluence admin without rights in the space: the space's menu links to the screen" has "$WORK/c-home.html" "manageSources.action?key=$SPACE"

code="$(page "$SA" "$WORK/s.html")"
check "space admin: screen opens (HTTP $code)" has "$WORK/s.html" "Add source"
check "space admin: sees the sources and their status" has "$WORK/s.html" "Status"
check "space admin: no Plain URL switch" bash -c "! grep -q 'id=\"allowPlainUrl\"' '$WORK/s.html'"

curl -sS -L -b "$SA" -o "$WORK/bind.html" "$SCREEN&configurableSourcesTypes=PLAIN_URL&plainUrlSourceName=ZZZ"
check "space admin: request parameters cannot change the offered types or the technical name" bash -c "! grep -q '<option>Plain URL' '$WORK/bind.html' && ! grep -q 'ZZZ' '$WORK/bind.html'"

code="$(page "$USER_J" "$WORK/u.html")"
curl -sS -b "$USER_J" -H 'Accept: application/json' -o "$WORK/me.json" "$BASE_URL/rest/api/user/current"
check "user without space admin rights: logged in, but no screen (HTTP $code)" bash -c "grep -q '\"username\":\"e2e-user\"' '$WORK/me.json' && ! grep -q 'Add source' '$WORK/u.html'"

# --- a space admin adds a source: pending, unusable
SA_TOKEN="$(token "$WORK/s.html")"
SOURCE_ADDED=1; post "$SA" "$SA_TOKEN" "$WORK/s2.html" rqAction=add newSourceName=e2e-source newSourceType=Git newSourceUrl=$SRC_URL newSourceUser=u newSourcePwd=p
check "space admin: the new source is listed as pending" row_status "$WORK/s2.html" e2e-source "Pending approval"
check "space admin: still no edit, delete or approve buttons, with a source listed" bash -c "grep -q 'e2e-source' '$WORK/s2.html' && ! grep -qE 'value=\"(edit|delete|approve|deactivate|activate)\"' '$WORK/s2.html'"
check "pending: not offered in the macro dialog" bash -c "sources_list '$ADMIN' | grep -q '^{' && ! sources_list '$ADMIN' | grep -q e2e-source"

# the macro on a page shows "no longer available" for a pending source
pageBody="<ac:structured-macro ac:name=\"mdrenderer-macro\"><ac:parameter ac:name=\"sourceName\">e2e-source</ac:parameter><ac:parameter ac:name=\"projectKey\">P</ac:parameter><ac:parameter ac:name=\"mainRepository\">r</ac:parameter><ac:parameter ac:name=\"pathToMarkdownFile\">README.md</ac:parameter></ac:structured-macro>"
PAGE_ID="$(curl -sS -b "$ADMIN" -X POST -H 'Content-Type: application/json' -H 'X-Atlassian-Token: no-check' \
  -d "{\"type\":\"page\",\"title\":\"e2e approval $(date +%s)\",\"space\":{\"key\":\"$SPACE\"},\"body\":{\"storage\":{\"value\":$(printf '%s' "$pageBody" | python3 -c 'import json,sys; print(json.dumps(sys.stdin.read()))'),\"representation\":\"storage\"}}}" \
  "$BASE_URL/rest/api/content" | python3 -c 'import json,sys; print(json.load(sys.stdin)["id"])')"
curl -sS -b "$ADMIN" -o "$WORK/view1.html" "$BASE_URL/pages/viewpage.action?pageId=$PAGE_ID"
check "pending source: the macro refuses it" has "$WORK/view1.html" "no longer available"

# --- a space admin cannot change anything else, even with a hand-made request
for action in "delete" "approve" "deactivate" "activate"; do
  post "$SA" "$SA_TOKEN" "$WORK/f.html" rqAction=$action pickedKey=e2e-source
  check "space admin: forged '$action' is refused" refused "$WORK/f.html" "Only a Confluence administrator"
done
curl -sS -L -b "$SA" -o "$WORK/f.html" "$SCREEN&rqAction=edit&pickedKey=e2e-source"
check "space admin: forged 'edit' is refused" refused "$WORK/f.html" "Only a Confluence administrator"
post "$SA" "$SA_TOKEN" "$WORK/f.html" rqAction=savePlainUrlChoice isChecked=true
check "space admin: forged Plain URL switch is refused" refused "$WORK/f.html" "Only a Confluence administrator"
post "$SA" "$SA_TOKEN" "$WORK/f.html" rqAction=add replacedName=e2e-source newSourceName=e2e-source newSourceType=Git newSourceUrl=$EVIL_URL newSourceUser=u newSourcePwd=p
check "space admin: forged overwrite of a source is refused" refused "$WORK/f.html" "Source with that name already exists"
page "$ADMIN" "$WORK/a2.html" > /dev/null
check "the pending source is unchanged and still pending" bash -c "grep -q '$SRC_URL' '$WORK/a2.html' && ! grep -q 'other.example.com' '$WORK/a2.html'"
check "the forged requests did not approve it" row_status "$WORK/a2.html" e2e-source "Pending approval"

# --- the Confluence admin approves
check "Confluence admin: sees the notice and the Approve button" bash -c "grep -q 'waiting for your approval' '$WORK/a2.html' && grep -q 'value=\"approve\"' '$WORK/a2.html'"
# what the Approve form of e2e-source carries (other sources of the instance may be waiting too)
shown="$(python3 -c 'import html,re,sys; m = re.search(r"name=\"shown\" value=\"([^\"]*)\"(?:(?!</form>).)*?name=\"pickedKey\" value=\"e2e-source\"", open(sys.argv[1]).read(), re.S); print(html.unescape(m.group(1)) if m else "")' "$WORK/a2.html")"
post "$ADMIN" "$(token "$WORK/a2.html")" "$WORK/a3stale.html" rqAction=approve pickedKey=e2e-source "shown=[\"GIT\",\"$OTHER_URL\",\"u\",false]"
check "Confluence admin: a stale Approve is refused" refused "$WORK/a3stale.html" "The source changed"
# what the page showed with only the type changed: refused only while the type is part of what is compared
post "$ADMIN" "$(token "$WORK/a2.html")" "$WORK/a3type.html" rqAction=approve pickedKey=e2e-source "shown=${shown/#\[\"GIT\"/[\"SUBVERSION\"}"
check "Confluence admin: a stale Approve of another type is refused" bash -c "[[ '$shown' == '[\"GIT\",'* ]] && grep -Eq 'id=\"errMsg\"[^>]*>The source changed' '$WORK/a3type.html'"
post "$ADMIN" "$(token "$WORK/a2.html")" "$WORK/a3.html" rqAction=approve pickedKey=e2e-source "shown=$shown"
check "Confluence admin: the source is Active after approval" row_status "$WORK/a3.html" e2e-source Active
check "approved: offered in the macro dialog" bash -c "sources_list '$ADMIN' | grep -q e2e-source"
# the first view after the plugin was (re)installed is slow to warm up: look again before calling it a failure
for _ in 1 2 3; do
  curl -sS -b "$ADMIN" -o "$WORK/view2.html" "$BASE_URL/pages/viewpage.action?pageId=$PAGE_ID"
  grep -qE 'Could not check whether|source rendering' "$WORK/view2.html" && break
  sleep 5
done
check "approved: the macro uses it (it now tries the unreachable server)" bash -c "grep -qE 'Could not check whether|source rendering' '$WORK/view2.html' && ! grep -q 'no longer available' '$WORK/view2.html'"

# --- the Confluence admin edits it: an empty password field keeps the saved one, but not for another URL
post "$ADMIN" "$(token "$WORK/a3.html")" "$WORK/e1.html" rqAction=add replacedName=e2e-source newSourceName=e2e-source newSourceType=Git newSourceUrl=$SRC_URL newSourceUser=u2 newSourcePwd=
check "Confluence admin: an edit without the password is saved (the saved one is kept)" bash -c "! grep -q 'id=\"errMsg\"[^>]*>[A-Z]' '$WORK/e1.html' && grep -q '<td>u2</td>' '$WORK/e1.html'"
check "edited: still Active" row_status "$WORK/e1.html" e2e-source Active
post "$ADMIN" "$(token "$WORK/e1.html")" "$WORK/e2.html" rqAction=add replacedName=e2e-source newSourceName=e2e-source newSourceType=Git newSourceUrl=$OTHER_URL newSourceUser=u2 newSourcePwd=
check "Confluence admin: another URL without the password is refused" refused "$WORK/e2.html" "Enter the password again"

# --- changes need the security token and POST, a Confluence admin's too
post "$ADMIN" "" "$WORK/x1.html" rqAction=delete pickedKey=e2e-source
check "Confluence admin: a change without the security token is refused" refused "$WORK/x1.html" "Security token is missing"
curl -sS -L -b "$ADMIN" -o "$WORK/x2.html" "$SCREEN&rqAction=delete&pickedKey=e2e-source"
check "Confluence admin: a change sent by GET is refused" refused "$WORK/x2.html" "Changes must be sent with POST"
check "the refused changes left the source in place" row_status "$WORK/x2.html" e2e-source Active

# --- the Confluence admin switches Plain URL on and off (the instance's own setting is put back at the end)
if grep -q 'id="allowPlainUrl"[^>]*checked' "$WORK/x2.html"; then PLAIN_URL_WAS=true; else PLAIN_URL_WAS=false; fi
post "$ADMIN" "$(token "$WORK/x2.html")" "$WORK/p1.html" rqAction=savePlainUrlChoice isChecked=true
check "Confluence admin: Plain URL switched on, its row is listed" bash -c "grep -q 'id=\"allowPlainUrl\"[^>]*checked' '$WORK/p1.html' && grep -q 'id=\"plainUrlRow\"' '$WORK/p1.html'"
check "Plain URL on: offered in the macro dialog" bash -c "sources_list '$ADMIN' | grep -q 'Plain URL'"
post "$ADMIN" "$(token "$WORK/p1.html")" "$WORK/p2.html" rqAction=edit "pickedKey=Plain URL"
check "Confluence admin: the Plain URL row does not open for editing" bash -c "grep -q 'id=\"newSourceName\"' '$WORK/p2.html' && ! grep -q 'id=\"replacedName\"[^>]*value=' '$WORK/p2.html'"
post "$ADMIN" "$(token "$WORK/p2.html")" "$WORK/p3.html" rqAction=savePlainUrlChoice isChecked=false
check "Confluence admin: Plain URL switched off, its row is gone" bash -c "! grep -q 'id=\"allowPlainUrl\"[^>]*checked' '$WORK/p3.html' && ! grep -q 'id=\"plainUrlRow\"' '$WORK/p3.html'"
check "Plain URL off: not offered in the macro dialog" bash -c "sources_list '$ADMIN' | grep -q '^{' && ! sources_list '$ADMIN' | grep -q 'Plain URL'"
post "$ADMIN" "$(token "$WORK/p3.html")" "$WORK/a3.html" rqAction=savePlainUrlChoice "isChecked=$PLAIN_URL_WAS"; PLAIN_URL_WAS=

# --- the Confluence admin switches it off and on again without deleting it
post "$ADMIN" "$(token "$WORK/a3.html")" "$WORK/a5.html" rqAction=deactivate pickedKey=e2e-source
check "Confluence admin: deactivated source is listed as Inactive" row_status "$WORK/a5.html" e2e-source Inactive
check "deactivated: not offered in the macro dialog" bash -c "sources_list '$ADMIN' | grep -q '^{' && ! sources_list '$ADMIN' | grep -q e2e-source"
curl -sS -b "$ADMIN" -o "$WORK/view3.html" "$BASE_URL/pages/viewpage.action?pageId=$PAGE_ID"
check "deactivated: the macro refuses it" has "$WORK/view3.html" "no longer available"
page "$SA" "$WORK/s3.html" > /dev/null
check "space admin: sees it as Inactive" row_status "$WORK/s3.html" e2e-source Inactive
check "space admin: no Activate button for the Inactive source" bash -c "! grep -qE 'value=\"(edit|delete|approve|deactivate|activate)\"' '$WORK/s3.html'"
post "$ADMIN" "$(token "$WORK/a5.html")" "$WORK/a6.html" rqAction=activate pickedKey=e2e-source
check "Confluence admin: activated again" row_status "$WORK/a6.html" e2e-source Active
check "activated: offered in the macro dialog again" bash -c "sources_list '$ADMIN' | grep -q e2e-source"

# --- clean up
post "$ADMIN" "$(token "$WORK/a6.html")" "$WORK/a4.html" rqAction=delete pickedKey=e2e-source
check "Confluence admin: deletes the source" bash -c "! grep -q 'e2e-source' '$WORK/a4.html'"
SOURCE_ADDED=  # the test page and the group membership go in cleanup

echo; [[ $fails -eq 0 ]] && echo "ALL PASSED" || { echo "$fails FAILED"; exit 1; }
