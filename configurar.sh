#!/bin/bash
# Pone la URL y la anon key de Supabase en las 3 partes del sistema.
# Uso (en Git Bash):  bash configurar.sh https://xxxx.supabase.co eyJhbGciOi...
set -e
[ $# -eq 2 ] || { echo "Uso: bash configurar.sh <URL> <ANON_KEY>"; exit 1; }
cd "$(dirname "$0")"

files=(
  "android/app/src/main/java/mx/tecnm/tlajomulco/horario/Store.kt"
  "web/admin/index.html"
  "web/eliminar-cuenta.html"
  "ios/Sources/Horario/Supabase.swift"
)
for f in "${files[@]}"; do
  sed -i -E "s#https://[A-Za-z0-9.-]+\.supabase\.co#$1#; s#(SUPABASE_KEY|supabaseKey) = \"[^\"]*\"#\1 = \"$2\"#" "$f"
  echo "listo: $f"
done
