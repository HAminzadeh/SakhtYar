'use strict';
const fs=require('node:fs'), path=require('node:path');
const root=fs.realpathSync(process.argv[2]);
const ts=require(path.join(root,'frontend','node_modules','typescript','lib','typescript.js'));
if(!/^5\.9\./.test(ts.version)) throw Error('Unsupported TypeScript');
const frontend=path.join(root,'frontend');
const configs=['tsconfig.app.json','tsconfig.node.json'];
const rows=[],apiCalls=[];let errors=0,files=0,unresolved=0;const covered=[];
function site(n) {
  if(!n)return null;
  const s=n.getSourceFile(), p=path.relative(root,s.fileName).split(path.sep).join('/');
  if(!p.startsWith('frontend/src/')||! /\.tsx?$/.test(p))return null;
  const start=n.getStart(s), end=n.getEnd();
  return {path:p,first:s.getLineAndCharacterOfPosition(start).line+1,last:s.getLineAndCharacterOfPosition(Math.max(start,end-1)).line+1,offset:start};
}
for(const config of configs){
  const name=path.join(frontend,config), raw=ts.readConfigFile(name,ts.sys.readFile);
  if(raw.error) {errors++;continue;}
  const cfg=ts.parseJsonConfigFileContent(raw.config,ts.sys,frontend);
  const program=ts.createProgram(cfg.fileNames,{...cfg.options,noEmit:true});
  errors+=cfg.errors.length+ts.getPreEmitDiagnostics(program).filter(d=>d.category===ts.DiagnosticCategory.Error).length;
  const checker=program.getTypeChecker();
  for(const s of program.getSourceFiles()){
    const source=site(s);if(!source||s.isDeclarationFile)continue;
    files++;covered.push(source.path);
    function visit(n){
      let target=null,kind=null;
      if(ts.isCallExpression(n)||ts.isNewExpression(n)){kind='TS_STATIC_CALL';target=checker.getResolvedSignature(n)?.declaration;
        if(ts.isCallExpression(n)&&target&&site(target)?.path==='frontend/src/api/client.ts'){
          let sym=checker.getSymbolAtLocation(n.expression);if(sym&&(sym.flags&ts.SymbolFlags.Alias))sym=checker.getAliasedSymbol(sym);
          if(sym?.getName()==='api'){
            const arg=n.arguments[0], opt=n.arguments[1];let route=null,method='GET';
            if(arg&&ts.isStringLiteral(arg))route=arg.text;
            if(arg&&ts.isTemplateExpression(arg))route=arg.head.text+arg.templateSpans.map(x=>'{}'+x.literal.text).join('');
            if(opt){method=null;if(ts.isObjectLiteralExpression(opt)&&!opt.properties.some(x=>ts.isSpreadAssignment(x)||x.name&&ts.isComputedPropertyName(x.name))){
              const methods=opt.properties.filter(x=>x.name&&(ts.isIdentifier(x.name)||ts.isStringLiteral(x.name))&&x.name.text==='method');
              if(!methods.length)method='GET';if(methods.length===1&&ts.isPropertyAssignment(methods[0])&&ts.isStringLiteral(methods[0].initializer))method=methods[0].initializer.text.toUpperCase();}}
            route=route?.split(/[?#]/,1)[0];if(route&&/^\/api\/[A-Za-z0-9_/{}/.-]{1,230}$/.test(route)&&['GET','POST','PUT','PATCH','DELETE'].includes(method))apiCalls.push({from:site(n),route,method});
          }
        }
      }
      if(ts.isImportDeclaration(n)||ts.isExportDeclaration(n)) {
        if(n.moduleSpecifier){kind='TS_RESOLVED_MODULE';target=checker.getSymbolAtLocation(n.moduleSpecifier)?.declarations?.[0];}
      }
      if(ts.isIdentifier(n)&&!kind){
        let symbol=checker.getSymbolAtLocation(n);
        if(symbol&&(symbol.flags&ts.SymbolFlags.Alias))symbol=checker.getAliasedSymbol(symbol);
        if(symbol?.declarations?.length===1){const d=symbol.declarations[0];if(d!==n.parent){kind='TS_SYMBOL_REFERENCE';target=d;}}
      }
      if(kind){const from=site(n),to=site(target);if(from&&to){rows.push({kind,from,to});if(rows.length>150000)throw Error('row limit');}else if(!target)unresolved++;}
      ts.forEachChild(n,visit);
    }
    visit(s);
  }
}
process.stdout.write(JSON.stringify({version:ts.version,errors,files,covered:[...new Set(covered)].sort(),unresolved,rows,apiCalls}));
