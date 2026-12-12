import {build} from 'esbuild';
import {mkdir,copyFile,rm} from 'node:fs/promises';
await mkdir('dist',{recursive:true});
await build({entryPoints:['src/app.ts'],bundle:true,format:'esm',target:'es2022',outfile:'dist/app.js',minify:true,legalComments:'external'});
await Promise.all(['index.html','style.css','icon.svg'].map(name=>copyFile('src/'+name,'dist/'+name)));
