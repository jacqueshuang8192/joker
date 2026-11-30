import { build } from "esbuild";
import { mkdir, readFile, rm, writeFile } from "node:fs/promises";
import { fileURLToPath } from "node:url";
import path from "node:path";

const root = fileURLToPath(new URL(".", import.meta.url));
const output = path.resolve(root, "../../backend/api/target/ops-web");
await rm(output, { recursive: true, force: true });
await mkdir(output, { recursive: true });
const result = await build({
  absWorkingDir: root,
  entryPoints: ["src/main.jsx"],
  outdir: output,
  bundle: true,
  minify: true,
  metafile: true,
  jsx: "automatic",
  target: ["es2020"],
  entryNames: "[name]-[hash]",
  assetNames: "assets/[name]-[hash]",
  loader: { ".woff2": "file", ".webp": "file", ".svg": "dataurl" },
  define: { "process.env.NODE_ENV": '"production"' },
  legalComments: "eof",
});
const asset = (ext) =>
  "./" +
  path
    .relative(
      output,
      path.resolve(
        root,
        Object.keys(result.metafile.outputs).find((key) => key.endsWith(ext)),
      ),
    )
    .split(path.sep)
    .join("/");
const html = await readFile(new URL("index.html", import.meta.url), "utf8");
await writeFile(
  path.join(output, "index.html"),
  html.replace("__SCRIPT__", asset(".js")).replace("__STYLE__", asset(".css")),
);
