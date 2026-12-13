"""Local MCP server. Each tool call checks the owner's current switch."""
import json
import sqlite3
import sys
from inbox import ROOT
import providers

def tool(name, description, fields):
    return {"name":name, "description":description, "inputSchema":{"type":"object",
        "properties":{k:{"type":"string","description":v} for k,v in fields.items()},
        "required":list(fields),"additionalProperties":False}}

tools = [
    tool("search_media","Search titles and identify missing artwork",{"search":"Text to find"}),
    tool("propose_edit","Submit one change for the owner to review",{
        "id":"Media ID", "field":"title, artist, series, album, description, lyrics or artwork",
        "value":"Text or base64 image bytes for artwork"})
]


def process(db, method, params):
    if method=="initialize":
        return {"protocolVersion":params["protocolVersion"],"capabilities":{"tools":{}},
                "serverInfo":{"name":"Crate media","version":"0.3.0"}}
    if method=="ping":
        return {}
    if not providers.setting(db,"MCP"):
        raise PermissionError
    if method=="tools/list":
        return {"tools":tools}
    if method!="tools/call":
        raise ValueError
    args = params["arguments"]
    if params["name"]=="search_media":
        result = providers.dispatch(db,{"op":"media","search":args["search"]})
    elif params["name"]=="propose_edit":
        result = providers.propose(db,args["id"],args["field"],args["value"])
    else:
        raise ValueError
    return {"content":[{"type":"text","text":json.dumps(result)}]}


if __name__=="__main__":
    db = sqlite3.connect(ROOT/"inbox.sqlite")
    for line in sys.stdin:
        message = json.loads(line)
        if "id" not in message:
            continue
        reply = {"id":message["id"],"jsonrpc":"2.0"}
        try:
            reply["result"] = process(db,message["method"],message.get("params",{}))
        except Exception:
            reply["error"] = {"code":-32603,"message":"Check owner permission and tool arguments."}
        print(json.dumps(reply),flush=True)
