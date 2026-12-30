// Sestaví a podepíše instalační soubor: node sestavit.js
// Potřebuje jen Android Studio, nic nestahuje.
const { execFileSync } = require('child_process'), fs = require('fs'), path = require('path'), crypto = require('crypto');
process.chdir(__dirname);
const sdk = process.env.LOCALAPPDATA + '/Android/Sdk', tools = sdk + '/build-tools/35.0.0/', platform = sdk + '/platforms/android-35/android.jar';
const jdk = 'C:/Program Files/Android/Android Studio/jbr/bin/';
const run = (file, args) => execFileSync(file, args, { stdio: ['ignore', 'inherit', 'inherit'] });
const java = (jar, main, args) => run(jdk + 'java.exe', ['-cp', tools + 'lib/' + jar, main, ...args]);
const debug = process.argv.includes('--ladeni');

const manifest = fs.readFileSync('AndroidManifest.xml', 'utf8'), version = manifest.match(/versionName="([^"]+)"/)[1];
const app = fs.readFileSync('assets/app.js', 'utf8').match(/VERSION = '([^']+)'/)[1];
if (app !== version) throw new Error(`Verze nesouhlasí: manifest ${version}, app.js ${app}`);

fs.rmSync('build', { recursive: true, force: true });
fs.mkdirSync('build/classes', { recursive: true });
fs.mkdirSync('build/dex');
run(tools + 'aapt2.exe', ['compile', '--dir', 'res', '-o', 'build/res.zip']);
// Zkušební verze smí stahovat aktualizaci i z tohoto počítače.
fs.writeFileSync('build/AndroidManifest.xml', debug ? manifest.replace('usesCleartextTraffic="false"', 'usesCleartextTraffic="true"') : manifest);
run(tools + 'aapt2.exe', ['link', '-I', platform, '--manifest', 'build/AndroidManifest.xml', '-A', 'assets', '--java', 'build/gen', ...(debug ? ['--debug-mode'] : []), '-o', 'build/app.apk', 'build/res.zip']);
run(jdk + 'javac.exe', ['-encoding', 'UTF-8', '-Xlint:-options', '--release', '11', '-cp', platform, '-d', 'build/classes',
  ...fs.readdirSync('src/io/github/mbiolek/prehrajto').map(f => 'src/io/github/mbiolek/prehrajto/' + f), 'build/gen/io/github/mbiolek/prehrajto/R.java']);
const classes = fs.readdirSync('build/classes/io/github/mbiolek/prehrajto').map(f => 'build/classes/io/github/mbiolek/prehrajto/' + f);
java('d8.jar', 'com.android.tools.r8.D8', ['--release', '--min-api', '23', '--lib', platform, '--output', 'build/dex', ...classes]);
run(jdk + 'jar.exe', ['uf0', 'build/app.apk', '-C', 'build/dex', 'classes.dex']);

// Bez stejného podpisu nejde nainstalovaná aplikace aktualizovat. Složku podpis nemazat ani nikam nenahrávat.
if (!fs.existsSync('podpis/klic.p12')) {
  fs.mkdirSync('podpis', { recursive: true });
  fs.writeFileSync('podpis/heslo.txt', crypto.randomBytes(24).toString('hex'));
  run(jdk + 'keytool.exe', ['-genkeypair', '-keystore', 'podpis/klic.p12', '-storetype', 'PKCS12', '-alias', 'prehrajto', '-keyalg', 'RSA', '-keysize', '3072',
    '-validity', '12000', '-dname', 'CN=prehraj-to', '-storepass:file', 'podpis/heslo.txt', '-keypass:file', 'podpis/heslo.txt']);
}
const out = debug ? 'build/prehraj-to-ladeni.apk' : `prehraj-to-${version}.apk`;
run(tools + 'zipalign.exe', ['-f', '-p', '4', 'build/app.apk', 'build/zarovnane.apk']);
java('apksigner.jar', 'com.android.apksigner.ApkSignerTool', ['sign', '--ks', 'podpis/klic.p12', '--ks-key-alias', 'prehrajto', '--ks-pass', 'file:podpis/heslo.txt', '--v4-signing-enabled', 'false', '--out', out, 'build/zarovnane.apk']);
java('apksigner.jar', 'com.android.apksigner.ApkSignerTool', ['verify', '--min-sdk-version', '23', out]);
console.log('Hotovo:', path.resolve(out), Math.round(fs.statSync(out).size / 1024) + ' kB');
