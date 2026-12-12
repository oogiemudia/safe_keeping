// Seals a file the way Forever Home and Golden Nest do (shared DC.seal), for the UI test. Usage: node seal_for_test.js <pubJwk> <keyId> <file> <metaJson>
const fs = require("fs"), path = require("path");
const DC = new Function(fs.readFileSync(path.join(__dirname, "doccheck.js"), "utf8") + "\nreturn DC;")();
(async () => {
  const [pub, keyId, file, meta] = process.argv.slice(2);
  const bytes = new Uint8Array(fs.readFileSync(file)), m = JSON.parse(meta);
  if (m.check) m.check.sha = await DC.sha256(bytes);
  const {item, ct} = await DC.seal(JSON.parse(pub), keyId, bytes, m);
  const parts = []; for (let o = 0; o < ct.length; o += 128 * 1024) parts.push(DC.b64e(ct.subarray(o, o + 128 * 1024)));
  process.stdout.write(JSON.stringify({item, parts, size: bytes.length}));
})();
