const fs = require('fs');
const path = require('path');

const root = path.resolve(__dirname, '..');

function parseStringKeys(xmlPath) {
  const content = fs.readFileSync(xmlPath, 'utf8');
  const keys = new Set();
  const regex = /<string\s+name="([^"]+)"/g;
  let m;
  while ((m = regex.exec(content)) !== null) {
    keys.add(m[1]);
  }
  return keys;
}

function checkParity(moduleName) {
  const enPath = path.join(root, moduleName, 'src/main/res/values/strings.xml');
  const esPath = path.join(root, moduleName, 'src/main/res/values-es/strings.xml');
  const enKeys = parseStringKeys(enPath);
  const esKeys = parseStringKeys(esPath);

  const missingInEs = [...enKeys].filter(k => !esKeys.has(k));
  const extraInEs = [...esKeys].filter(k => !enKeys.has(k));
  if (missingInEs.length || extraInEs.length) {
    throw new Error(`${moduleName} i18n parity failed. Missing in es: ${missingInEs.join(', ')}; Extra in es: ${extraInEs.join(', ')}`);
  }
  console.log(`[PASS] ${moduleName} i18n parity: ${enKeys.size} keys matched (en/es)`);
}

function checkLayouts(moduleName) {
  const layoutDir = path.join(root, moduleName, 'src/main/res/layout');
  const files = fs.readdirSync(layoutDir).filter(f => f.endsWith('.xml'));
  const attrRegex = /(android:text|app:title|app:subtitle|android:contentDescription)="([^"]+)"/g;
  for (const file of files) {
    const content = fs.readFileSync(path.join(layoutDir, file), 'utf8');
    let m;
    while ((m = attrRegex.exec(content)) !== null) {
      const val = m[2];
      if (!val.startsWith('@string/')) {
        throw new Error(`Hardcoded string in ${moduleName}/${file}: ${m[1]}="${val}"`);
      }
    }
  }
  console.log(`[PASS] ${moduleName} layouts (${files.length} files): zero hardcoded strings`);
}

function checkAppIdParity() {
  const appGradle = fs.readFileSync(path.join(root, 'app/build.gradle'), 'utf8');
  const wearGradle = fs.readFileSync(path.join(root, 'wear/build.gradle'), 'utf8');
  const appMatch = appGradle.match(/applicationId\s+"([^"]+)"/);
  const wearMatch = wearGradle.match(/applicationId\s+"([^"]+)"/);
  if (!appMatch || !wearMatch || appMatch[1] !== wearMatch[1]) {
    throw new Error('applicationId mismatch between :app and :wear');
  }
  console.log(`[PASS] Shared applicationId: ${appMatch[1]}`);
}

checkParity('app');
checkParity('wear');
checkLayouts('app');
checkLayouts('wear');
checkAppIdParity();
