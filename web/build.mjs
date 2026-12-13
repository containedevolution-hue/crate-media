import {build} from 'esbuild';
import {mkdir,copyFile,rm} from 'node:fs/promises';
await mkdir('dist',{recursive:true});
await build({entryPoints:['src/app.ts','src/sessions.ts'],bundle:true,format:'esm',target:'es2022',outdir:'dist',splitting:true,minify:true,legalComments:'external'});
await Promise.all(['index.html','style.css','icon.svg'].map(name=>copyFile('src/'+name,'dist/'+name)));
