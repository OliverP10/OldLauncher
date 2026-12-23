"""A pretend mail server, so that the emulator's Gmail has a mailbox to write emails from. Keeps nothing, sends nothing on,
and can only be reached from this computer.

    python tools/pretend_mail.py      and leave it running, for the gmail jobs in helper_jobs.py

To put it in Gmail, once: Add an email address, Other, test@oldlauncher.test, Manual setup, Personal (IMAP), any password.
The server is 10.0.2.2 both times. It can't connect until Edit settings is pressed, and the security type set to None with
port 1143 for incoming and 1025 for outgoing. The jobs also need a contact called Oliver, with oliver@example.com.
"""
import socketserver, threading, re, sys, datetime
MAILS=[b"From: Sue Smith <sue@example.com>\r\nTo: test@oldlauncher.test\r\nSubject: Hello\r\nDate: Wed, 23 Dec 2026 10:00:00 +0000\r\nMessage-ID: <1@example.com>\r\nMIME-Version: 1.0\r\nContent-Type: text/plain; charset=utf-8\r\n\r\nLovely to see you on Sunday.\r\n"]
def say(*a): print(datetime.datetime.now().strftime("%H:%M:%S"),*a,flush=True)
class Imap(socketserver.StreamRequestHandler):
    def put(self,s): self.wfile.write(s if isinstance(s,bytes) else s.encode()+b"\r\n"); self.wfile.flush()
    def handle(self):
        self.put("* OK [CAPABILITY IMAP4rev1 AUTH=PLAIN] ready")
        box="INBOX"
        while True:
            line=self.rfile.readline()
            if not line: return
            while (m:=re.search(rb"\{(\d+)(\+?)\}\r?\n$",line)):
                if not m[2]: self.put("+ go")
                line=line[:m.start()]+b'"'+self.rfile.read(int(m[1])).replace(b"\r\n",b"\\n")+b'"'+self.rfile.readline()
            text=line.decode("utf-8","replace").strip()
            tag,_,rest=text.partition(" "); up=rest.upper(); say("IMAP",(re.sub(r"(?i)(login \S+).*",r"\1 ...",rest))[:150])
            uid=up.startswith("UID "); 
            if uid: rest=rest[4:]; up=up[4:]
            n=len(MAILS) if box.upper()=="INBOX" else 0
            if up.startswith("CAPABILITY"): self.put("* CAPABILITY IMAP4rev1 AUTH=PLAIN")
            elif up.startswith("AUTHENTICATE"):
                if len(rest.split())<3: self.put("+ "); self.rfile.readline()
            elif up.startswith("LIST") or up.startswith("LSUB"):
                if rest.rstrip().endswith('""'): self.put('* LIST (\\Noselect) "/" ""')
                else:
                    for b in ("INBOX","Sent","Drafts","Trash"): self.put(f'* LIST (\\HasNoChildren{"" if b=="INBOX" else " "+chr(92)+b}) "/" "{b}"')
            elif up.startswith("SELECT") or up.startswith("EXAMINE"):
                box=rest.split(None,1)[1].strip('"'); n=len(MAILS) if box.upper()=="INBOX" else 0
                self.put("* FLAGS (\\Seen \\Answered \\Flagged \\Deleted \\Draft)"); self.put(f"* {n} EXISTS"); self.put("* 0 RECENT"); self.put("* OK [UIDVALIDITY 1] ok"); self.put(f"* OK [UIDNEXT {n+1}] ok"); self.put("* OK [PERMANENTFLAGS (\\Seen \\Deleted \\*)] ok")
                self.put(f"{tag} OK [READ-WRITE] done"); continue
            elif up.startswith("STATUS"): self.put(f'* STATUS {rest.split()[1]} (MESSAGES {len(MAILS)} UIDNEXT {len(MAILS)+1} UIDVALIDITY 1 UNSEEN 0 RECENT 0)')
            elif up.startswith("SEARCH"): self.put("* SEARCH"+"".join(f" {i+1}" for i in range(n)))
            elif up.startswith("FETCH"):
                for i in range(n):
                    m=MAILS[i]; head,_,body=m.partition(b"\r\n\r\n"); head+=b"\r\n\r\n"; out=[f"UID {i+1}".encode()]
                    if "FLAGS" in up: out.append(b"FLAGS (\\Seen)")
                    if "INTERNALDATE" in up: out.append(b'INTERNALDATE "23-Dec-2026 10:00:00 +0000"')
                    if "RFC822.SIZE" in up: out.append(f"RFC822.SIZE {len(m)}".encode())
                    if "ENVELOPE" in up: out.append(b'ENVELOPE ("Wed, 23 Dec 2026 10:00:00 +0000" "Hello" (("Sue Smith" NIL "sue" "example.com")) NIL NIL (("t" NIL "test" "oldlauncher.test")) NIL NIL NIL "<1@example.com>")')
                    if "BODYSTRUCTURE" in up: out.append(b'BODYSTRUCTURE ("TEXT" "PLAIN" ("CHARSET" "utf-8") NIL NIL "7BIT" %d 1 NIL NIL NIL)'%len(body))
                    for sec in re.findall(r"BODY(?:\.PEEK)?\[([^\]]*)\]",rest,re.I):
                        d=head if "HEADER" in sec.upper() else m if sec=="" else body
                        out.append(b"BODY[%s] {%d}\r\n"%(sec.encode(),len(d))+d)
                    self.put(b"* %d FETCH ("%(i+1)+b" ".join(out)+b")\r\n")
            elif up.startswith("LOGOUT"): self.put("* BYE"); self.put(f"{tag} OK bye"); return
            self.put(f"{tag} OK done")
class Smtp(socketserver.StreamRequestHandler):
    def put(self,s): self.wfile.write(s.encode()+b"\r\n"); self.wfile.flush()
    def handle(self):
        self.put("220 pretend ESMTP")
        while line:=self.rfile.readline():
            up=line.decode("utf-8","replace").strip().upper()
            if up.startswith("EHLO"): self.put("250-pretend"); self.put("250 AUTH PLAIN LOGIN")
            elif up.startswith("AUTH PLAIN"):
                if len(up.split())<3: self.put("334 "); self.rfile.readline()
                self.put("235 ok")
            elif up.startswith("AUTH LOGIN"):
                for q in ("VXNlcm5hbWU6","UGFzc3dvcmQ6"): self.put("334 "+q); self.rfile.readline()
                self.put("235 ok")
            elif up.startswith("DATA"):
                self.put("354 go"); d=[]
                while (l:=self.rfile.readline()) not in (b".\r\n",b""): d.append(l.decode("utf-8","replace"))
                say("SENT EMAIL\n"+"".join(d)); self.put("250 ok")
            elif up.startswith("QUIT"): self.put("221 bye"); return
            else:
                if up.startswith("RCPT"): say("SMTP",up)
                self.put("250 ok")
class S(socketserver.ThreadingTCPServer): allow_reuse_address=True; daemon_threads=True
threading.Thread(target=S(("127.0.0.1",1143),Imap).serve_forever,daemon=True).start()
say("ready"); S(("127.0.0.1",1025),Smtp).serve_forever()
