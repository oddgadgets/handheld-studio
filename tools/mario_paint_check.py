#!/usr/bin/env python3
"""Does Mario Paint take these saves? Runs the game's own check and unpacking code (out of your own game file) on them.

    python3 tools/mario_paint_check.py game.sfc save.srm [save.srm ...]

A small 65816, enough for single routines; no screen, no sound. Nothing of the game is in here.
PaintSaveTest writes saves to try: MARIO_PAINT_SAVES=folder with .srm files, then look in its "made" folder.
"""
import sys, struct

OPS='''brk s,ora dxi,cop s,ora sr,tsb d,ora d,asl d,ora dil,php,ora #m,asl a,phd,tsb abs,ora abs,asl abs,ora l
bpl r,ora diy,ora di,ora sriy,trb d,ora dx,asl dx,ora dily,clc,ora ay,inc a,tcs,trb abs,ora ax,asl ax,ora lx
jsr abs,and dxi,jsl l,and sr,bit d,and d,rol d,and dil,plp,and #m,rol a,pld,bit abs,and abs,rol abs,and l
bmi r,and diy,and di,and sriy,bit dx,and dx,rol dx,and dily,sec,and ay,dec a,tsc,bit ax,and ax,rol ax,and lx
rti,eor dxi,wdm s,eor sr,mvp mv,eor d,lsr d,eor dil,pha,eor #m,lsr a,phk,jmp abs,eor abs,lsr abs,eor l
bvc r,eor diy,eor di,eor sriy,mvn mv,eor dx,lsr dx,eor dily,cli,eor ay,phy,tcd,jml l,eor ax,lsr ax,eor lx
rts,adc dxi,per rl,adc sr,stz d,adc d,ror d,adc dil,pla,adc #m,ror a,rtl,jmp ai,adc abs,ror abs,adc l
bvs r,adc diy,adc di,adc sriy,stz dx,adc dx,ror dx,adc dily,sei,adc ay,ply,tdc,jmp axi,adc ax,ror ax,adc lx
bra r,sta dxi,brl rl,sta sr,sty d,sta d,stx d,sta dil,dey,bit #m,txa,phb,sty abs,sta abs,stx abs,sta l
bcc r,sta diy,sta di,sta sriy,sty dx,sta dx,stx dy,sta dily,tya,sta ay,txs,txy,stz abs,sta ax,stz ax,sta lx
ldy #x,lda dxi,ldx #x,lda sr,ldy d,lda d,ldx d,lda dil,tay,lda #m,tax,plb,ldy abs,lda abs,ldx abs,lda l
bcs r,lda diy,lda di,lda sriy,ldy dx,lda dx,ldx dy,lda dily,clv,lda ay,tsx,tyx,ldy ax,lda ax,ldx ay,lda lx
cpy #x,cmp dxi,rep s,cmp sr,cpy d,cmp d,dec d,cmp dil,iny,cmp #m,dex,wai,cpy abs,cmp abs,dec abs,cmp l
bne r,cmp diy,cmp di,cmp sriy,pei d,cmp dx,dec dx,cmp dily,cld,cmp ay,phx,stp,jml ail,cmp ax,dec ax,cmp lx
cpx #x,sbc dxi,sep s,sbc sr,cpx d,sbc d,inc d,sbc dil,inx,sbc #m,nop,xba,cpx abs,sbc abs,inc abs,sbc l
beq r,sbc diy,sbc di,sbc sriy,pea abs,sbc dx,inc dx,sbc dily,sed,sbc ay,plx,xce,jsr axi,sbc ax,inc ax,sbc lx'''
OPS=[(o.split()+[''])[:2] for l in OPS.split('\n') for o in l.split(',')]
LEN={'':0,'a':0,'s':1,'d':1,'dx':1,'dy':1,'di':1,'dxi':1,'diy':1,'dil':1,'dily':1,'sr':1,'sriy':1,'abs':2,'ax':2,'ay':2,'ai':2,'axi':2,'ail':2,'l':3,'lx':3,'r':1,'rl':2,'mv':2}
assert len(OPS)==256
class Cpu:
    def __init__(s,rom,sram):
        s.rom=rom; s.sram=bytearray(sram); s.w=bytearray(0x20000); s.a=s.x=s.y=0; s.sp=0x1FF; s.d=0; s.db=0; s.pb=0; s.pc=0; s.n=s.v=s.z=s.c=0; s.m=s.xf=0; s.i=1; s.io={}; s.steps=0; s.odd=set()
    def rd(s,ad):
        b=ad>>16&255; o=ad&0xffff
        if b in(0x7e,0x7f): return s.w[(b&1)<<16|o]
        if 0x70<=b<0x74: return s.sram[o&0x7fff] if o<0x8000 else 0
        if (b&0x7f)<0x40:
            if o<0x2000: return s.w[o]
            if o<0x8000: s.odd.add(('r',hex(o))); return s.io.get(o,0)
        return s.rom[((b&0x7f)<<15|o&0x7fff)%len(s.rom)]
    def wr(s,ad,v):
        b=ad>>16&255; o=ad&0xffff; v&=255
        if b in(0x7e,0x7f): s.w[(b&1)<<16|o]=v
        elif 0x70<=b<0x74 and o<0x8000: s.sram[o&0x7fff]=v
        elif (b&0x7f)<0x40 and o<0x2000: s.w[o]=v
        else: s.odd.add(('w',hex(o))); s.io[o]=v
    def r2(s,a): return s.rd(a)|s.rd(a+1)<<8
    def r3(s,a): return s.r2(a)|s.rd(a+2)<<16
    def push(s,v,n):
        for k in range(n-1,-1,-1): s.wr(s.sp,v>>8*k); s.sp=s.sp-1&0xffff
    def pull(s,n):
        v=0
        for k in range(n): s.sp=s.sp+1&0xffff; v|=s.rd(s.sp)<<8*k
        return v
    def p(s): return s.n<<7|s.v<<6|s.m<<5|s.xf<<4|s.i<<2|s.z<<1|s.c
    def setp(s,v):
        s.n=v>>7&1;s.v=v>>6&1;s.m=v>>5&1;s.xf=v>>4&1;s.i=v>>2&1;s.z=v>>1&1;s.c=v&1
        if s.xf: s.x&=255;s.y&=255
    def nz(s,v,w): s.n=v>>(w-1)&1; s.z=int(v&((1<<w)-1)==0)
    def ea(s,mode,at):
        B=s.db<<16; o=s.rd(at); D=s.d
        if mode=='d': return D+o&0xffff
        if mode=='dx': return D+o+s.x&0xffff
        if mode=='dy': return D+o+s.y&0xffff
        if mode=='di': return B|s.r2(D+o)
        if mode=='dxi': return B|s.r2(D+o+s.x&0xffff)
        if mode=='diy': return (B|s.r2(D+o))+s.y
        if mode=='dil': return s.r3(D+o)
        if mode=='dily': return s.r3(D+o)+s.y
        if mode=='sr': return s.sp+o&0xffff
        if mode=='sriy': return (B|s.r2(s.sp+o))+s.y
        w=s.r2(at)
        if mode=='abs': return B|w
        if mode=='ax': return (B|w)+s.x
        if mode=='ay': return (B|w)+s.y
        if mode=='l': return s.r3(at)
        if mode=='lx': return s.r3(at)+s.x
        raise Exception(mode)
    def step(s):
        at=s.pb<<16|s.pc; op,mode=OPS[s.rd(at)]; s.steps+=1
        ln=(2-s.m) if mode=='#m' else (2-s.xf) if mode=='#x' else LEN[mode]; arg=at+1; s.pc=s.pc+1+ln&0xffff
        wide=8 if (s.xf if op in('ldx','ldy','stx','sty','cpx','cpy') else s.m) else 16; mask=(1<<wide)-1
        def load():
            e=arg if mode[0]=='#' else s.ea(mode,arg); return s.rd(e) if wide==8 else s.r2(e)
        def store(e,v):
            s.wr(e,v)
            if wide==16: s.wr(e+1,v>>8)
        def setA(v):
            v&=mask; s.a=v if wide==16 else s.a&0xff00|v; s.nz(v,wide)
        if op in('lda',): setA(load())
        elif op in('ldx','ldy'): v=load(); setattr(s,op[2],v); s.nz(v,wide)
        elif op in('sta','stx','sty','stz'): store(s.ea(mode,arg),{'a':s.a,'x':s.x,'y':s.y,'z':0}[op[2]])
        elif op=='ora': setA(s.a|load())
        elif op=='and': setA(s.a&load())
        elif op=='eor': setA(s.a^load())
        elif op in('adc','sbc'):
            v=load(); v=v if op=='adc' else v^mask; a=s.a&mask; t=a+v+s.c; s.c=int(t>mask); s.v=int(bool(~(a^v)&(a^t)&(1<<wide-1))); setA(t)
        elif op in('cmp','cpx','cpy'): a=(s.a if op=='cmp' else getattr(s,op[2]))&mask; v=load(); s.c=int(a>=v); s.nz(a-v&mask,wide)
        elif op=='bit':
            v=load(); s.z=int(s.a&v&mask==0)
            if mode[0]!='#': s.n=v>>wide-1&1; s.v=v>>wide-2&1
        elif op in('asl','lsr','rol','ror','inc','dec','tsb','trb'):
            if mode=='a': v=s.a&mask
            else: e=s.ea(mode,arg); v=s.rd(e) if wide==8 else s.r2(e)
            if op in('tsb','trb'): s.z=int(s.a&v&mask==0); r=(v|s.a if op=='tsb' else v&~s.a)&mask; store(e,r); return
            c=s.c
            if op in('asl','rol'): s.c=v>>wide-1; r=(v<<1|(c if op=='rol' else 0))&mask
            elif op in('lsr','ror'): s.c=v&1; r=v>>1|(c<<wide-1 if op=='ror' else 0)
            else: r=v+(1 if op=='inc' else -1)&mask
            if mode=='a': setA(r)
            else: store(e,r); s.nz(r,wide)
        elif mode=='r':
            t={'bpl':not s.n,'bmi':s.n,'bvc':not s.v,'bvs':s.v,'bcc':not s.c,'bcs':s.c,'bne':not s.z,'beq':s.z,'bra':1}[op]
            if t: v=s.rd(arg); s.pc=s.pc+v-256*(v>127)&0xffff
        elif op=='brl': s.pc=s.pc+s.r2(arg)&0xffff
        elif op=='per': s.push(s.pc+s.r2(arg)&0xffff,2)
        elif op=='pea': s.push(s.r2(arg),2)
        elif op=='pei': s.push(s.r2(s.d+s.rd(arg)),2)
        elif op=='jsl': s.push(s.pb,1); s.push(s.pc-1&0xffff,2); v=s.r3(arg); s.pb=v>>16; s.pc=v&0xffff
        elif op=='jsr': s.push(s.pc-1&0xffff,2); s.pc=s.r2(arg) if mode=='abs' else s.r2(s.pb<<16|s.r2(arg)+s.x&0xffff)
        elif op=='jmp': s.pc=s.r2(arg) if mode=='abs' else s.r2(s.r2(arg)) if mode=='ai' else s.r2(s.pb<<16|s.r2(arg)+s.x&0xffff)
        elif op=='jml': v=s.r3(arg) if mode=='l' else s.r3(s.r2(arg)); s.pb=v>>16; s.pc=v&0xffff
        elif op=='rts': s.pc=s.pull(2)+1&0xffff
        elif op=='rtl': s.pc=s.pull(2)+1&0xffff; s.pb=s.pull(1)
        elif op=='rep': s.setp(s.p()&~s.rd(arg))
        elif op=='sep': s.setp(s.p()|s.rd(arg))
        elif op=='php': s.push(s.p(),1)
        elif op=='plp': s.setp(s.pull(1))
        elif op=='pha': s.push(s.a,wide//8)
        elif op=='pla': setA(s.pull(wide//8))
        elif op in('phx','phy'): s.push(getattr(s,op[2]),2-s.xf)
        elif op in('plx','ply'): v=s.pull(2-s.xf); setattr(s,op[2],v); s.nz(v,8 if s.xf else 16)
        elif op=='phb': s.push(s.db,1)
        elif op=='plb': s.db=s.pull(1); s.nz(s.db,8)
        elif op=='phk': s.push(s.pb,1)
        elif op=='phd': s.push(s.d,2)
        elif op=='pld': s.d=s.pull(2); s.nz(s.d,16)
        elif op in('inx','iny','dex','dey'): W=8 if s.xf else 16; v=getattr(s,op[2])+(1 if op[0]=='i' else -1)&((1<<W)-1); setattr(s,op[2],v); s.nz(v,W)
        elif op in('tax','tay','tsx','txy','tyx'): W=8 if s.xf else 16; v=(s.sp if op[1]=='s' else getattr(s,op[1]))&((1<<W)-1); setattr(s,op[2],v); s.nz(v,W)
        elif op in('txa','tya'): setA(getattr(s,op[1]))
        elif op=='txs': s.sp=s.x
        elif op=='tcs': s.sp=s.a
        elif op=='tcd': s.d=s.a; s.nz(s.d,16)
        elif op=='tdc': s.a=s.d; s.nz(s.a,16)
        elif op=='tsc': s.a=s.sp; s.nz(s.a,16)
        elif op=='xba': s.a=(s.a>>8|s.a<<8)&0xffff; s.nz(s.a&255,8)
        elif op in('clc','sec'): s.c=int(op=='sec')
        elif op in('sei','cli'): s.i=int(op=='sei')
        elif op=='clv': s.v=0
        elif op=='nop': pass
        elif op in('mvn','mvp'):
            db,sb=s.rd(arg),s.rd(arg+1); s.db=db; k=1 if op=='mvn' else -1
            while 1:
                s.wr(db<<16|s.y,s.rd(sb<<16|s.x)); s.x=s.x+k&0xffff; s.y=s.y+k&0xffff; s.a=s.a-1&0xffff
                if s.a==0xffff: break
        else: raise Exception('%06X %s %s'%(at,op,mode))
    def call(s,ad,top=9_000_000,stop=None):
        s.push(0xEE,1); s.push(0xFFFE,2); s.pb=ad>>16; s.pc=ad&0xffff
        while (s.pb,s.pc)!=(0xEE,0xFFFF):
            s.step()
            if s.steps>top: raise Exception('too long at %02X:%04X'%(s.pb,s.pc))
def dis(rom,at,end,m=0,x=0):
    c=Cpu(rom,bytes(0x8000))
    while at<end:
        o=c.rd(at); op,mode=OPS[o]; ln=(2-m) if mode=='#m' else (2-x) if mode=='#x' else LEN[mode]; b=[c.rd(at+1+i) for i in range(ln)]; v=sum(q<<8*i for i,q in enumerate(b))
        if op=='rep': m&=~(v>>5&1); x&=~(v>>4&1)
        if op=='sep': m|=v>>5&1; x|=v>>4&1
        t='$%04X'%((at+2+v-256*(v>127))&0xffff) if mode=='r' else ('%0*X'%(ln*2,v) if ln else '')
        print('%02X:%04X %s %s %s'%(at>>16,at&0xffff,op,mode,t)); at+=1+ln


CHECK = bytes.fromhex('a900008f821900a90370'); UNBITS = 0x01F21D; UNCOPY = 0x01EF36; SIZE = 0xBA52
def unpack(d):
    """The same in Python: the bits through the tree at 0x800, then copies and runs."""
    size = struct.unpack_from('<H', d, 0x7FE)[0]; t = struct.unpack_from('<1024H', d, 0x800); lz = []; p = 0
    for v in struct.unpack_from('<%dH' % (size // 2 - 0x400), d, 0x1000):
        for k in range(15, -1, -1):
            p = t[p // 2 + (v >> k & 1)]
            if t[p // 2] == 0: lz.append(t[p // 2 + 1] & 255); p = 0
    out = bytearray(); i = 0
    while i < len(lz) - 1 and len(out) < SIZE:
        lo, hi = lz[i], lz[i + 1]; i += 2
        if hi >= 0x80:
            for _ in range(hi - 0x80): out.append(out[-lo])
        else: n = hi * 256 + lo; out += bytes(lz[i:i + n]); i += n
    return bytes(out[:SIZE])
def game(rom, sav):
    """Whether the game's check takes [sav], and what the game unpacks from it."""
    c = Cpu(rom, sav); c.call(0x8000 | rom.find(CHECK)); ok = c.w[0x1982] == 1
    c = Cpu(rom, sav); c.w[0x12000:0x12000 + 0x7800] = c.sram[0x800:]; c.w[0x54D] = 2
    c.push(c.r2(0x7007FE), 2); c.call(UNBITS); c.call(UNCOPY)
    return ok, bytes(c.w[0x4400:0x4400 + SIZE])
if __name__ == '__main__':
    if len(sys.argv) < 3: sys.exit(__doc__)
    rom = open(sys.argv[1], 'rb').read(); rom = rom[len(rom) % 1024:]
    if rom.find(CHECK) != 0x56D3: sys.exit('Only the Japanese/American game: the routines are elsewhere in this one.')
    bad = 0
    for f in sys.argv[2:]:
        d = open(f, 'rb').read(); d = d[len(d) % 1024:][:0x8000]
        try: ok, out = game(rom, d); same = out == unpack(d)
        except Exception as e: ok = same = False; print(f, e)
        print(f, 'taken' if ok else 'REFUSED', 'and unpacked the same' if same else 'BUT UNPACKED DIFFERENTLY'); bad += not (ok and same)
    sys.exit(bad)
