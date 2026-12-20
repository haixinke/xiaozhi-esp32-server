const fs=require('node:fs');
const path=require('node:path');
const read=file=>fs.readFileSync(path.resolve(__dirname,'..',file),'utf8');
const embed=source=>source.replace(/art\/(?:day|night|atlas)\.webp/g,file=>
  'data:image/webp;base64,'+fs.readFileSync(path.resolve(__dirname,'..',file)).toString('base64'));
const html=read('index.html')
  .replace('<link rel="stylesheet" href="style.css">',()=>'<style>'+embed(read('style.css'))+'</style>')
  .replace(/<script src="([a-z]+\.js)"><\/script>/g,(_,file)=>'<script>'+embed(read(file))+'</script>');
fs.writeFileSync(process.argv[2],html,{flag:'wx'});
