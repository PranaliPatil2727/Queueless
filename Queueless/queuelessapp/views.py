from django.http import JsonResponse
from django.contrib.auth.decorators import login_required
from django.views.decorators.http import require_POST
from .models import Service, QueueEntry
from django.shortcuts import render, redirect, get_object_or_404
from django.utils import timezone
from django.contrib.auth.models import User
from django.contrib.auth import authenticate, login
from django.contrib import messages
from django.contrib.auth import logout



def home(request):
    return render(request, 'homepage.html')


def login_page(request):
    if request.method == 'POST':
        email = request.POST.get('username', '').strip()
        password = request.POST.get('password', '')

        try:
            user_obj = User.objects.get(email__iexact=email)
            user = authenticate(request, username=user_obj.username, password=password)
        except User.DoesNotExist:
            user = None

        if user is not None:
            login(request, user)
            return redirect('client_dashboard')

        messages.error(request, 'Invalid email or password.')

    return render(request, 'login.html')


def register_page(request):
    if request.method == 'POST':
        username = request.POST.get('username', '').strip()
        email = request.POST.get('email', '').strip()
        password = request.POST.get('password', '')
        confirm_password = request.POST.get('confirm-password', '')

        if not username or not email or not password:
            messages.error(request, 'Please fill in all required fields.')
        elif password != confirm_password:
            messages.error(request, 'Passwords do not match.')
        elif User.objects.filter(username=username).exists():
            messages.error(request, 'Username already exists.')
        else:
            User.objects.create_user(
                username=username,
                email=email,
                password=password
            )
            messages.success(request, 'Account created successfully! Please log in.')
            return redirect('login')

    return render(request, 'registration.html')


def services_page(request):
    services = Service.objects.all()

    return render(request, 'services.html', {
        'services': services
    })


# ---------- NEW: helper to find the user's current ticket ----------
ACTIVE_STATUSES = ['WAITING', 'SERVING']


def get_active_entry(user):
    return (
        QueueEntry.objects
        .filter(user=user, status__in=ACTIVE_STATUSES)
        .select_related('service')
        .order_by('-joined_at')
        .first()
    )


NEAR_AT = 2   # "approaching" alert when this many people (or fewer) are ahead

CATEGORY_ICONS = {
    'College': 'school',
    'Government Office': 'account_balance',
    'Hospital': 'local_hospital',
    'Bank': 'payments',
}

# (banner colours, badge colours)
TONES = {
    'info':    ('bg-surface-container-low text-on-surface', 'bg-surface-container text-primary'),
    'warn':    ('bg-[#FEF3C7] text-[#B45309]', 'bg-[#FEF3C7] text-[#B45309]'),
    'success': ('bg-green-50 text-green-800', 'bg-green-100 text-green-800'),
    'danger':  ('bg-error-container text-on-error-container', 'bg-error-container text-on-error-container'),
}


def get_current_entry(user):
    """The active ticket, or today's finished (completed/skipped) ticket."""
    entry = (
        QueueEntry.objects
        .filter(user=user)
        .select_related('service')
        .order_by('-joined_at')
        .first()
    )
    if entry is None:
        return None
    if entry.status in ACTIVE_STATUSES:
        return entry
    if timezone.localtime(entry.joined_at).date() == timezone.localdate():
        return entry
    return None


def build_ticket_context(user):
    entry = get_current_entry(user)
    ctx = {
        'entry': entry, 'is_active': False, 'ahead': 0, 'position': 0,
        'wait': 0, 'steps': [], 'banner': None, 'status_label': '',
        'category_icon': 'confirmation_number',
    }
    if entry is None:
        return ctx

    status = entry.status
    ahead = 0
    if status == 'WAITING':
        ahead = QueueEntry.objects.filter(
            service=entry.service,
            status__in=ACTIVE_STATUSES,
            queue_number__lt=entry.queue_number
        ).count()

    # Message and colour for the banner
    if status == 'WAITING' and ahead == 0:
        text, tone, icon = 'You are next! Please stay close to the counter.', 'warn', 'notifications_active'
    elif status == 'WAITING' and ahead <= NEAR_AT:
        text = f"Your turn is approaching! {ahead} {'person' if ahead == 1 else 'people'} ahead of you."
        tone, icon = 'warn', 'notifications_active'
    elif status == 'WAITING':
        text, tone, icon = f'You are in the queue. {ahead} people ahead of you.', 'info', 'hourglass_top'
    elif status == 'SERVING':
        text, tone, icon = 'It is your turn! Please go to the counter now.', 'success', 'campaign'
    elif status == 'COMPLETED':
        text, tone, icon = 'Your service is complete. Thank you!', 'success', 'check_circle'
    else:
        text = 'You were skipped because you were not present when called. You can join the queue again.'
        tone, icon = 'danger', 'info'

    # Which step of the flow is the ticket on?
    if status == 'WAITING':
        stage = 2 if ahead <= NEAR_AT else 1
    elif status == 'SERVING':
        stage = 3
    elif status == 'COMPLETED':
        stage = 5
    else:               # skipped: only the first step was reached
        stage = 2

    titles = [
        ('Waiting', 'Check-in confirmed in digital queue'),
        ('Your Turn Approaching', 'Only a few people are ahead of you'),
        ('Now Serving', 'Please go to the counter'),
        ('Completed', 'Your service is finished'),
    ]
    steps = []
    for n, (title, desc) in enumerate(titles, start=1):
        if n < stage:
            state = 'done'
        elif n == stage and status != 'SKIPPED':
            state = 'current'
        else:
            state = 'upcoming'
        steps.append({'title': title, 'desc': desc, 'state': state})

    ctx.update({
        'is_active': status in ACTIVE_STATUSES,
        'ahead': ahead,
        'position': ahead + 1,
        'wait': ahead * entry.service.average_service_time,
        'steps': steps,
        'banner': {'text': text, 'icon': icon, 'box': TONES[tone][0], 'badge': TONES[tone][1]},
        'status_label': 'Now Serving' if status == 'SERVING' else entry.get_status_display(),
        'category_icon': CATEGORY_ICONS.get(entry.service.category, 'confirmation_number'),
    })
    return ctx


# ---------- CHANGED: dashboard now sends the ticket to the template ----------
@login_required
def client_dashboard(request):
    context = build_ticket_context(request.user)
    context['history'] = (
        QueueEntry.objects
        .filter(user=request.user, status__in=['COMPLETED', 'SKIPPED'])
        .select_related('service')
        .order_by('-joined_at')[:5]
    )
    return render(request, 'client_dashboard.html', context)


@login_required
def queue_status(request):
    return render(request, 'queue_status.html', build_ticket_context(request.user))



# ---------- CHANGED: blocks a second active ticket ----------
@login_required
@require_POST
def join_queue(request):
    service_id = request.POST.get('service_id')

    try:
        service = Service.objects.get(id=service_id)
    except (Service.DoesNotExist, ValueError, TypeError):
        return JsonResponse(
            {'error': 'Invalid service selected.'},
            status=400
        )

    existing = get_active_entry(request.user)
    if existing:
        return JsonResponse(
            {'error': f'You already have an active ticket ({existing.ticket_number}). Leave it first.'},
            status=400
        )

    last_entry = QueueEntry.objects.filter(
        service=service
    ).order_by('-queue_number').first()

    next_number = (
        last_entry.queue_number + 1 if last_entry else 1
    )

    entry = QueueEntry.objects.create(
        user=request.user,
        service=service,
        queue_number=next_number
    )

    return JsonResponse({
        'success': True,
        'ticket_number': f'Q-{entry.queue_number}',
        'service_name': service.name,
        'category': service.get_category_display(),
        'wait_time': service.average_service_time
    })


# ---------- NEW: leave the queue (deletes the ticket) ----------
@login_required
@require_POST
def leave_queue(request):
    try:
        entry = QueueEntry.objects.filter(
            id=request.POST.get('entry_id'),
            user=request.user,
            status__in=ACTIVE_STATUSES
        ).first()
    except (ValueError, TypeError):
        entry = None

    if not entry:
        return JsonResponse({'error': 'Ticket not found.'}, status=404)

    entry.delete()
    return JsonResponse({'success': True})

@login_required
def receipt(request, entry_id):
    entry = get_object_or_404(
        QueueEntry.objects.select_related('service'),
        id=entry_id, user=request.user
    )
    return render(request, 'receipt.html', {'entry': entry})


def logout_page(request):
    logout(request)
    return redirect('home')