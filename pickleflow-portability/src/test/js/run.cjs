// Runs the WebAssembly build of PortableCore in Node; exits non-zero if it fails to load or throws.
const [dir, loader] = process.argv.slice(2);
require(loader);
(async () => {
  const teavm = await globalThis.TeaVM.wasmGC.load(dir + "/classes.wasm");
  teavm.exports.main([]);
})().catch(error => {
  console.error("The portable core failed in WebAssembly:", error);
  process.exit(1);
});
