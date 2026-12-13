import {build} from 'esbuild';
import {mkdir,copyFile,rm,cp} from 'node:fs/promises';
await mkdir('dist',{recursive:true});
await build({entryPoints:['src/app.ts','src/sessions.ts'],bundle:true,format:'esm',target:'es2022',outdir:'dist',splitting:true,minify:true,legalComments:'external'});
await Promise.all(['index.html','style.css','icon.svg'].map(name=>copyFile('src/'+name,'dist/'+name)));

await mkdir('dist/games',{recursive:true});
await build({entryPoints:['src/games/player.ts'],bundle:true,format:'esm',target:'es2022',outfile:'dist/games/player.js',minify:true,legalComments:'external'});
for(const name of ['index.html','player.css','gb-player.js'])await copyFile('src/games/'+name,'dist/games/'+name);
await cp('src/games/vendor','dist/games/vendor',{recursive:true});
await copyFile('../artwork/icon-192.png','dist/icon.png');
