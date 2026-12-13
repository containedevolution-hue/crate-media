const MAX_ROM=16_000_000,MAX_ZIP=32*1024*1024,MAX_TOTAL=128*1024*1024;
export async function cartridges(file:File):Promise<File[]>{
    if(/\.(gb|gbc)$/i.test(file.name)){if(file.size<0x150||file.size>MAX_ROM)throw Error('Choose a cartridge under 16 MB.');return [file];}
    if(!/\.zip$/i.test(file.name)||file.size>MAX_ZIP)throw Error('Choose .gb, .gbc, or a ZIP under 32 MB.');
    const buffer=await file.arrayBuffer(),v=new DataView(buffer);let end=-1;
    for(let p=v.byteLength-22;p>=Math.max(0,v.byteLength-65557);p--)if(v.getUint32(p,true)===0x06054b50){end=p;break}
    if(end<0||v.getUint16(end+4,true)!==0||v.getUint16(end+6,true)!==0)throw Error('Choose a regular single-file ZIP archive.');
    const count=v.getUint16(end+10,true);if(count>5000)throw Error('Choose a smaller cartridge collection.');
    let p=v.getUint32(end+16,true),total=0;const files:File[]=[];
    for(let i=0;i<count;i++){
        if(p+46>end||v.getUint32(p,true)!==0x02014b50)throw Error('The ZIP directory is damaged.');
        const flags=v.getUint16(p+8,true),method=v.getUint16(p+10,true),crc=v.getUint32(p+16,true),compressed=v.getUint32(p+20,true),size=v.getUint32(p+24,true),n=v.getUint16(p+28,true),extra=v.getUint16(p+30,true),comment=v.getUint16(p+32,true),local=v.getUint32(p+42,true);
        if(p+46+n+extra+comment>end)throw Error('The ZIP directory is damaged.');
        const name=new TextDecoder().decode(new Uint8Array(buffer,p+46,n)).replace(/\\/g,'/');p+=46+n+extra+comment;
        if(!/\.(gb|gbc)$/i.test(name)||name.startsWith('__MACOSX/'))continue;
        if(files.length>=50||size<0x150||size>MAX_ROM||(total+=size)>MAX_TOTAL||flags&1||![0,8].includes(method))throw Error('Use up to 50 unencrypted cartridges, each under 16 MB and 128 MB combined.');
        if(local+30>v.byteLength||v.getUint32(local,true)!==0x04034b50)throw Error('A cartridge entry is damaged.');
        const start=local+30+v.getUint16(local+26,true)+v.getUint16(local+28,true);if(start+compressed>v.byteLength)throw Error('A cartridge entry is incomplete.');
        const raw=new Uint8Array(buffer,start,compressed);let bytes:Uint8Array;
        if(method===0)bytes=raw;else{
            const reader=new Blob([raw]).stream().pipeThrough(new DecompressionStream('deflate-raw')).getReader();const chunks:Uint8Array[]=[];let length=0;
            try{while(true){const next=await reader.read();if(next.done)break;length+=next.value.length;if(length>size||length>MAX_ROM)throw Error('A ZIP entry exceeds its declared size.');chunks.push(next.value);}}finally{await reader.cancel().catch(()=>{});}
            bytes=new Uint8Array(length);let offset=0;for(const chunk of chunks){bytes.set(chunk,offset);offset+=chunk.length;}
        }
        if(bytes.length!==size||crc32(bytes)!==crc)throw Error('A cartridge failed the ZIP integrity check.');
        files.push(new File([bytes as Uint8Array<ArrayBuffer>],name.split('/').pop()!,{type:'application/octet-stream'}));
    }
    if(!files.length)throw Error('This ZIP contains no Game Boy or Game Boy Color cartridges.');return files;
}
function crc32(bytes:Uint8Array){let crc=0xffffffff;for(const byte of bytes){crc^=byte;for(let i=0;i<8;i++)crc=(crc>>>1)^(crc&1?0xedb88320:0);}return (crc^0xffffffff)>>>0;}
export async function importGames(files:FileList,onStatus:(s:string)=>void){
    async function request(path:string,body:unknown,method='POST'){const r=await fetch('/api/v1/'+path,{credentials:'same-origin',method,headers:body instanceof Blob?{}:{'Content-Type':'application/json'},body:body instanceof Blob?body:JSON.stringify(body)});const data=await r.json();if(!r.ok)throw Error(data.error||'The game could not be copied.');return data;}
    for(const selected of Array.from(files))for(const file of await cartridges(selected)){
        onStatus('Adding '+file.name+'…');const hash=Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256',await file.arrayBuffer()))).map(n=>n.toString(16).padStart(2,'0')).join('');
        const spec={request_id:crypto.randomUUID(),name:file.name,kind:'games',size:file.size,sha256:hash};
        let transfer=await request('transfers/uploads',spec);
        while(!transfer.complete&&transfer.offset<file.size){const path=`transfers/uploads/${transfer.id}?offset=${transfer.offset}`;try{transfer=await request(path,file.slice(transfer.offset,transfer.offset+4*1024*1024),'PUT');}catch(error){const retry=await fetch('/api/v1/transfers/uploads/'+transfer.id,{credentials:'same-origin'});if(!retry.ok)throw error;const resumed=await retry.json();if(resumed.offset===transfer.offset)throw error;transfer=resumed;}}
        if(!transfer.complete)await request(`transfers/uploads/${transfer.id}/complete`,{});
    }onStatus('Games added. They appear after indexing.');
}
