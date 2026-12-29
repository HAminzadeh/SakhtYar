"""Conservative PostgreSQL DDL subset; no SQL execution or schema reconstruction."""
import re

TOKEN = re.compile(r"""(?P<space>\s+)|(?P<line>--[^\r\n]*)|(?P<block>/\*)|(?P<dollar>\$(?:[A-Za-z_][A-Za-z0-9_]*)?\$)|(?P<string>')|(?P<quoted>")|(?P<ident>[A-Za-z_][A-Za-z_0-9$]*)|(?P<punct>[(),.;])|(?P<other>.)""",re.S)
IDENT=re.compile(r"[A-Za-z_][A-Za-z_0-9$]{0,127}")

def lex(text):
    """Emit only tokens needed for DDL names, never literals/comment text."""
    i=0;line=1;out=[]
    while i<len(text):
        m=TOKEN.match(text,i)
        kind=m.lastgroup;s=m.group();end=m.end()
        if kind=="block":
            depth=1
            while depth:
                match=re.search(r"/\*|\*/",text[end:])
                if not match:raise ValueError("unclosed comment")
                depth+=1 if match.group()=="/*" else -1
                end+=match.end()
                if depth>64:raise ValueError("comment nesting limit")
        elif kind=="dollar":
            stop=text.find(s,end)
            if stop<0:raise ValueError("unclosed dollar string")
            end=stop+len(s);out.append(("<literal>",line))
        elif kind in ("string","quoted"):
            # Quoted names deliberately unresolved; E strings/backslash escapes not guessed.
            if kind=="string" and i and text[i-1:i].lower()=="e":
                raise ValueError("escape string dialect unsupported")
            while True:
                stop=text.find(s,end)
                if stop<0:raise ValueError("unclosed SQL quote")
                end=stop+1
                if end>=len(text) or text[end]!=s:break
                end+=1
            out.append(("<quoted>" if kind=="quoted" else "<literal>",line))
        elif kind not in ("space","line"):
            out.append((s.lower() if kind=="ident" else s,line))
        line+=text.count("\n",i,end);i=end
        if len(out)>200000:raise ValueError("SQL token limit")
    return out

def name(tokens,i):
    if i>=len(tokens) or not IDENT.fullmatch(tokens[i][0]):return None,i
    parts=[tokens[i][0]];i+=1
    while i+1<len(tokens) and tokens[i][0]=="." and IDENT.fullmatch(tokens[i+1][0]):
        parts.append(tokens[i+1][0]);i+=2
    return ".".join(parts),i

def statements(tokens):
    start=0;depth=0
    for i,(t,_) in enumerate(tokens):
        if t=="(":depth+=1
        elif t==")":depth-=1
        if depth<0 or depth>64:raise ValueError("SQL parenthesis depth")
        if t==";" and depth==0:
            if i>start:yield tokens[start:i]
            start=i+1
    if depth:raise ValueError("unclosed SQL parentheses")
    if start<len(tokens):yield tokens[start:]

def facts(text):
    result=[];unsupported=0
    def add(kind,token,symbol,target="",owner=""):result.append((kind,token[1],symbol,target,owner))
    for st in statements(lex(text)):
        words=[t for t,_ in st]
        if words[:2]==["create","table"]:
            i=2
            if words[i:i+3]==["if","not","exists"]:i+=3
            table,i=name(st,i)
            if not table or i>=len(st) or st[i][0]!="(":unsupported+=1;continue
            add("SQL_TABLE_DECLARED",st[0],table)
            depth=1;start=i+1
            chunks=[]
            for j in range(i+1,len(st)):
                t=words[j]
                if t=="(":depth+=1
                elif t==")":depth-=1
                if (t=="," and depth==1) or (t==")" and depth==0):
                    if start<j:chunks.append(st[start:j])
                    start=j+1
                if depth==0:break
            for chunk in chunks:
                w=[t for t,_ in chunk]
                if w[0] not in ("constraint","primary","foreign","unique","check","exclude","like") and len(w)>1 and IDENT.fullmatch(w[0]):
                    add("SQL_COLUMN_DECLARED",chunk[0],table+"."+w[0],owner=table)
                if w[0] in ("constraint","primary","foreign","unique","check","exclude"):
                    add("SQL_CONSTRAINT_CANDIDATE",chunk[0],table,w[0])
                # Within a declaration, reference name is lexical only, not validated.
                for k,word in enumerate(w):
                    if word=="references":
                        target,_=name(chunk,k+1)
                        if target:add("SQL_REFERENCE_DECLARED",chunk[k],table,target)
            continue
        if words[:2]==["alter","table"]:
            table,i=name(st,2)
            if table and words[i:i+2]==["rename","to"]:
                target,_=name(st,i+2)
                if target:add("SQL_TABLE_RENAME_DECLARED",st[0],table,target);continue
            if table and words[i:i+2]==["rename","column"]:
                col,j=name(st,i+2)
                if col and words[j:j+1]==["to"]:
                    target,_=name(st,j+1)
                    if target:add("SQL_COLUMN_RENAME_DECLARED",st[0],table+"."+col,target,table);continue
        if words[:2]==["create","index"] or words[:3]==["create","unique","index"]:
            i=2 if words[1]=="index" else 3
            if words[i:i+3]==["if","not","exists"]:i+=3
            idx,j=name(st,i)
            if idx and words[j:j+1]==["on"]:
                table,_=name(st,j+1)
                if table:add("SQL_INDEX_DECLARED",st[0],idx,table);continue
        unsupported+=1
    return result,unsupported
