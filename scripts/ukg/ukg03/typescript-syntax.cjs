// Use the project's already installed TypeScript compiler; do not install or execute project code.
const fs = require('node:fs');
const path = require('node:path');
const ts = require(path.resolve(process.argv[2], 'frontend/node_modules/typescript/lib/typescript.js'));
if (!/^5\.9\./.test(ts.version)) throw Error('Expected project TypeScript 5.9.x');
const input = JSON.parse(fs.readFileSync(0, 'utf8'));
for (const item of input) {
  const source = ts.createSourceFile(item.path, fs.readFileSync(item.file, 'utf8'),
    ts.ScriptTarget.Latest, true, item.path.endsWith('.tsx') ? ts.ScriptKind.TSX : ts.ScriptKind.TS);
  const facts = [];
  const add = (kind, node, symbol='', target='') => {
    const first = source.getLineAndCharacterOfPosition(node.getStart(source)).line + 1;
    const last = source.getLineAndCharacterOfPosition(Math.max(node.getStart(source), node.end-1)).line + 1;
    facts.push({kind,first,last,symbol,target});
  };
  function visit(n) {
    if (ts.isImportDeclaration(n) && ts.isStringLiteral(n.moduleSpecifier)) {
      // Only a lexical module specifier, never arbitrary strings from the source.
      const target = n.moduleSpecifier.text;
      add('TS_IMPORT',n,'',/^[\w@./-]{1,250}$/.test(target) ? target : '<unresolved>');
    }
    if ((ts.isFunctionDeclaration(n)||ts.isClassDeclaration(n)||ts.isInterfaceDeclaration(n)||ts.isTypeAliasDeclaration(n)) && n.name)
      add('TS_DECLARATION',n,n.name.text,ts.SyntaxKind[n.kind]);
    if (ts.isVariableDeclaration(n) && ts.isIdentifier(n.name) && n.initializer &&
        (ts.isArrowFunction(n.initializer)||ts.isFunctionExpression(n.initializer)))
      add('TS_DECLARATION',n,n.name.text,'Function');
    if (ts.isCallExpression(n)) {
      const e=n.expression;
      const name=ts.isIdentifier(e)?e.text:ts.isPropertyAccessExpression(e)?e.name.text:'<dynamic>';
      add('TS_CALL_UNRESOLVED',n,'',name);
    }
    if (ts.isJsxOpeningElement(n)||ts.isJsxSelfClosingElement(n))
      add('TS_JSX',n,'',ts.isIdentifier(n.tagName)?n.tagName.text:'<dynamic>');
    ts.forEachChild(n,visit);
  }
  if (!source.parseDiagnostics.length) visit(source);
  process.stdout.write(JSON.stringify({path:item.path,status:source.parseDiagnostics.length?'PARSE_ERROR':'NO_TYPECHECK',facts})+'\n');
}
