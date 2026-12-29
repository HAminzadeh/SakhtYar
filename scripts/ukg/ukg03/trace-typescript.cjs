// Candidate links only: recognize the project's imported API wrapper, not arbitrary strings.
const fs = require('node:fs');
const path = require('node:path');
const root = process.argv[2];
const ts = require(path.resolve(root,'frontend/node_modules/typescript/lib/typescript.js'));
if (!/^5\.9\./.test(ts.version)) throw Error('Expected TypeScript 5.9.x');
const input = JSON.parse(fs.readFileSync(0,'utf8'));
for (const item of input) {
  const s = ts.createSourceFile(item.path,fs.readFileSync(item.file,'utf8'),ts.ScriptTarget.Latest,true,
    item.path.endsWith('.tsx') ? ts.ScriptKind.TSX : ts.ScriptKind.TS);
  const bindings = new Set();
  for(const n of s.statements) if(ts.isImportDeclaration(n) && ts.isStringLiteral(n.moduleSpecifier)) {
    const spec = n.moduleSpecifier.text;
    if (!spec.startsWith('.')) continue;
    const resolved = path.posix.normalize(path.posix.join(path.posix.dirname(item.path),spec));
    if (!['frontend/src/api/client','frontend/src/api/client.ts'].includes(resolved)) continue;
    const b = n.importClause?.namedBindings;
    if (b && ts.isNamedImports(b)) for(const e of b.elements) if((e.propertyName || e.name).text==='api' && !e.isTypeOnly) bindings.add(e.name.text);
  }
  const rows=[];
  function visit(n) {
    if(ts.isCallExpression(n) && ts.isIdentifier(n.expression) && bindings.has(n.expression.text)) {
      const a=n.arguments[0]; const opts=n.arguments[1];
      let route=null; let method='GET';
      if(a && ts.isStringLiteral(a)) route=a.text;
      if(a && ts.isTemplateExpression(a)) route=a.head.text+a.templateSpans.map(x=>'{}'+x.literal.text).join('');
      if(opts) {
        method=null;
        if(ts.isObjectLiteralExpression(opts) && !opts.properties.some(p=>ts.isSpreadAssignment(p)||p.name&&ts.isComputedPropertyName(p.name))) {
          const methods=opts.properties.filter(p=>p.name && (ts.isIdentifier(p.name)||ts.isStringLiteral(p.name)) && p.name.text==='method');
          if(methods.length===0) method='GET';
          if(methods.length===1 && ts.isPropertyAssignment(methods[0]) && ts.isStringLiteral(methods[0].initializer)) method=methods[0].initializer.text.toUpperCase();
        }
      }
      // Strip query/fragment; literal query values never leave the adapter.
      route=route?.split(/[?#]/,1)[0];
      if(route && /^\/api\/[A-Za-z0-9_/{}/.-]{1,230}$/.test(route) && ['GET','POST','PUT','PATCH','DELETE'].includes(method)) {
        rows.push({line:s.getLineAndCharacterOfPosition(n.getStart(s)).line+1,method,route});
      }
    }
    ts.forEachChild(n,visit);
  }
  if(!s.parseDiagnostics.length) visit(s);
  process.stdout.write(JSON.stringify({path:item.path,rows})+'\n');
}
